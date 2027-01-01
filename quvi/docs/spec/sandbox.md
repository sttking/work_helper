# Sandbox — Business Intent

> ID prefix: SBX
> Related: `orchestrator_adapter` (the channel an orchestrator's sidecar speaks; AGH-I30 — the wall is what lets an orchestrator keep its own tools) · `data_layer` · `deployment`

## 1. Purpose / Why

An agent's work on a conversation's files and programs needs a world to run in, and a deployment chooses how closed that world is: no process at all, one container per conversation, or (later) one pod. The files are the same in every choice; what changes is what can be run and who isolates it. Keeping the files (the workspace) and the running (the executor) apart lets a deployment move between choices by configuration alone, lets a deployment without a container runtime run unchanged, and lets the model be shown only the tools its choice supports.

## 2. Vocabulary

### States

| State | Of | Meaning |
|---|---|---|
| none | tier | No process runs: the shell is an interpreter inside the agent, and its limits are the isolation. |
| container | tier | One container and one volume per conversation, on a docker the deployment names — this host's or another box's. |
| RUNNING | sandbox | The conversation's container exists and runs. |
| STOPPED | sandbox | The container is stopped, for being idle or before another person's turn; its volume is kept. |
| DISCARDING | sandbox | The conversation is gone but docker did not answer; the sweep finishes the removal. |

### Actions

| Action | Meaning |
|---|---|
| make | Create the conversation's named volume, put the workspace's files in it, and create the container that mounts it. |
| reuse | Run the next call in the container that exists. |
| stop | Stop a container, keeping its volume: one that is idle, or one whose next turn is another person's (SBX-I19). |
| start | Start a stopped container again. |
| replace | Remove a container made for an old image or volume layout and make a new one over the same volume. |
| discard | Remove the container and the volume, and the row that names them. |
| sweep | The periodic work that stops idle containers and removes expired or half-removed ones. |
| refuse | Answer a call with a rejection that names no host detail and runs nothing. |

### Other terms

- **tier**: the sandbox choice of a deployment: `none`, `container`, `pod`.
- **workspace**: the files of a conversation — uploads, text extracted from them, what the agent writes under `outputs/`, and results of MCP tools saved under `tool-results/` (TSC-I8); it exists in every tier, on the agent's own disk.
- **volume**: the conversation's named docker volume in the container tier. It holds a copy of the workspace that files reach by stream, never by a host path.
- **carry**: put the workspace's changed files into the volume before a command, and take what the container wrote under `outputs/` out of it after (SBX-I12).
- **executor**: what runs a shell script and an orchestrator's channel process for a conversation in a tier.
- **session workspace**: the workspace as quvi-data keeps it for the operator tools' session, on quvi-data's disk; quring's counterpart is the workspace of a conversation.
- **read window**: the one token window a deployment sets for every read tool. A read returns a share of it and the caller reads on from the point the response names (SBX-C4, TR-C8, DOC-C3). It is one setting, not a value per tool, because quvi-data calls no model and cannot ask the reading model's own window.
- **wall**: the container's closed edges — no network, a read-only root, no capability, only the conversation's volume.

## 3. Invariants

#### SBX-I1 · The tier is a deployment setting and the default needs no container runtime
- **Applies to**: the sandbox tier of a deployment
- **Rule**: tier `none`, which is also the default, runs the interpreter, which starts no process, and never calls, looks for or requires a container runtime. Tier `container` runs the container executor and calls the runtime only when a conversation first needs it. Any other value stops the start and names the value.
- **Why**: a deployment that cannot run containers is the common case, and a customer's docker is theirs to provide; a tier that does not exist yet must stop the start, not fall back to a looser one.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: `NodeToolHandlersMatchRegistrationTest`
<!-- /generated -->

#### SBX-I2 · A conversation has one container and one volume
- **Applies to**: a conversation in tier `container`
- **Rule**: the first call makes one container and one volume for the conversation, and every later call reuses them. The volume is a named docker volume that points at no host path and carries the conversation's workspace (SBX-I12), so the files an upload, an extraction and the shell see are the same files. Two conversations never share a container or a volume.
- **See**: SBX-I12
- **Why**: the conversation is the unit of context and of the files; sharing a container across people would need per-person users inside it and would let one conversation see another's processes.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### SBX-I3 · The container is closed on every side
- **Applies to**: every container the executor makes
- **Rule**: the container has no network, or only the one network the deployment names, which must reach what SBX-I14 lists and nothing else; it has a read-only root with a small writable temporary area, no Linux capability, no privilege gain, a memory, CPU and process-count ceiling when the deployment sets one, and the same user as the workspace directory's owner. It mounts the conversation's volume and nothing else, and the volume is writable throughout except the person's uploads and the text extracted from them, which are root-owned and read-only to the container's user (SBX-I4); its home, and so the tools and caches it installs, is a directory of the volume that no workspace listing shows. The host's docker socket and host paths never enter it. The one-shot container that writes files into the volume (SBX-I12) is closed the same way — no network, a read-only root, no privilege gain, the same ceilings — and takes back only the three capabilities that setting owners and overwriting need; it runs a script fixed by the agent, never the model's code.
- **See**: SBX-I4 · SBX-I12 · SBX-I14
- **Why**: code the model writes runs here, so the container must hold even when the code is hostile: a network is a way to send data out, a socket is a way to become the host, and a shared user would let the container's files be unreadable by the agent.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/sandbox/ContainerArgs.java` · `quvi-agent/src/main/java/com/daquv/quviagent/sandbox/SandboxSettings.java`
- **Tests**: none
<!-- /generated -->

#### SBX-I4 · Files and running are separate: an upload is not rewritten, and only `outputs/` reaches the person
- **Applies to**: the workspace and the executor of any tier
- **Rule**: the workspace does not depend on the tier, and the executor does not own files. Two things hold in every tier, and one more in tier `container`:
  - what a person uploaded, and the text extracted from it, is not changed, moved or removed by the executor
  - what reaches the workspace, and so the person, is `outputs/` and nothing else (SBX-I12)
  - the rest of the conversation's volume is the executor's own to write — installed tools, build products, dependency caches, a home directory (`HOME`, a directory the workspace listing never shows, the same place an orchestrator with tools of its own uses) — and it stays for as long as the volume lives. The tier's temporary area stays small and is not where those go. The volume has no size limit of its own; its life ends with the container's (SBX-I5). Tier `none` has no such place: its interpreter writes only under `outputs/`.
- **See**: AGH-I30 · SBX-I5 · SBX-I12
- **Why**: a person's original must not be rewritten by the agent in one tier and not in another, and moving between tiers must not move files. A write list of one directory leaves a program nowhere to keep its tools and caches, so it put them under `outputs/`, which the carry brings out beside the person's results. The volume is a copy made for this conversation: what a program breaks there it breaks for itself, so what must hold is the original, and the one thing that leaves is `outputs/`.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### SBX-I5 · A container's life follows use and the conversation, and the volume outlives the container
- **Applies to**: a container and its volume
- **Rule**: hiding the conversation (CNM-I22) discards the container and the volume when no turn runs in it; the workspace's files on the agent's disk stay. A container made for an old image or volume layout is replaced at the conversation's next call, and the volume is kept (a volume of an old layout that points at a host path is made again as a named volume — the files are the workspace's). While background work runs in it, the container is used as it is and replaced at the first call after the work is over (CCH-I42b); only a call that needs the other kind of container, the orchestrator's instead of the standard one or the reverse (SBX-I15), replaces it at once. A STOPPED container is started again by the next call. A RUNNING container with nothing running in it and unused for longer than the idle limit is stopped, and the volume is kept; a command a wait is for counts as running in it (SWT-I8). When the default chat finishes the conversation (SBS-I14), a container with nothing running in it is stopped at once, and the volume is kept. A container STOPPED for longer than the stopped limit is discarded with its volume. A discard that cannot reach docker leaves the row DISCARDING and the sweep repeats it. A limit of zero turns that limit off.
- **See**: SBX-I6
- **Why**: a conversation resumes with its files after hours, so stopping must not lose them, and a new image must not cost the conversation its files; the removal of a hidden conversation's container must not depend on docker being up at that moment.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### SBX-I6 · A container belongs to the instance that made it unless docker is shared
- **Applies to**: a conversation's container when more than one agent instance runs
- **Rule**: the database holds one row per conversation naming the instance that made the container, its image, its state and when it was last used. Where the instances do not share docker, only that instance uses, stops or removes the container, and another instance refuses the call; where the deployment declares docker shared, every instance uses and sweeps it. On a shared docker a container another live instance works in is never stopped, replaced or removed: an instance with a command or a channel open in a container keeps its last use current for as long as it is open, a conversation whose turn runs on another live instance is left alone by the sweep and by a new image, a discard of a container another instance uses or used within the last few minutes leaves the row DISCARDING and the sweep removes it once no turn runs there, and only one instance at a time starts, stops, replaces or removes a conversation's container — a call that meets another instance's stop waits for it and then starts the container again. A sweep touches only the containers its instance may touch and is safe to run twice.
- **See**: SBX-I5
- **Why**: a container lives in one docker's world, so another instance that acted on it would act on a thing it cannot see; the row lets every instance tell whose it is and when it was last used. What runs in a container is known only to the instance that runs it, so on a shared docker the row has to say it, or the other instance would read a turn longer than the idle limit as an idle container and cut it.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### SBX-I7 · The model is shown only the tools the tier supports
- **Applies to**: the tool list and the capabilities of a deployment
- **Rule**: the shell tool is described for the shell the tier has (an interpreter that runs a fixed set of commands, or a real shell in a container), and code execution is announced only by a tier that has it. The capabilities name the tier, and name the shell and code execution only where the conversation face gives a session a workspace.
- **See**: SBX-C1
- **Why**: a tool the model is shown but cannot use is one the model calls.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### SBX-I8 · A conversation's workspace is the person's who made it
- **Applies to**: the conversation face's workspace, its file tools, and the upload, list and download of its files
- **Rule**: where the deployment has a workspace, each conversation gets one, owned by the person who made the conversation. Only that person uploads to it, lists it and downloads from it, and only the turns that person starts are offered the file tools, the Canvas tools (CW-I26) and `SaveResultToFile`, and get result files. `SaveResultToFile` is offered only while the data server offers the page read it saves from — a turn without the data server's tools is not shown it. Another participant is refused, and their turns run without the file tools; a person outside the conversation is told there is no such conversation.
- **See**: SBX-I7 · SBX-C1 · CW-I26
- **Why**: a turn reads data with the permissions of the person who started it, and what it writes into the workspace keeps that data. One workspace shared by the participants would hand what one person may read to another, past the data server's gate — sharing files between participants waits for its own design (quvi#10568).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### SBX-I9 · An image reaches the model only through `view` or a tool's result, only where images are admitted, and only for that turn
- **Applies to**: images (png, jpg, gif, webp) in a conversation's workspace, the composer that takes them, and the images an attached MCP server puts in a tool result
- **Rule**:
  - the composer takes an image where the capabilities say `imageAttachments` (SBX-C1), and tells the person when they do not say `imageInput` (CW-I20)
  - image attachment is open to a person only where both say so: the deployment's own switch, which closes it for everyone, and the floor of image attachments — a System Admin picks it in the settings, from nobody through System Admin, Universe Admin and anyone holding a built-in role or a Custom Role to everyone, and it is open to everyone until one does. The floor is read for the person asking, from their account as it is then; a person whose account cannot be read is closed
  - the shell's `view <image>` shows one image to the model in a user message after that iteration's tool results, never inside a tool result. It is refused with a reason when the model does not take images (LLM-I11, read at that moment), when image attachment is closed for the person whose workspace it is, when the file is not one of those formats, or when it has to be made smaller and cannot be read. In the container tier a script that is only `view <image>` is answered by the agent, for any file that shell can read: one the workspace does not hold, since only `outputs/` comes back to it, is read from the container as the shell's user. `view` inside a longer script there is the container's own and finds nothing
  - an image an attached MCP server puts in a tool result is shown the same way — in a user message after that iteration's tool results that says it is the tool's output — where the model takes images and image attachment is open to the person whose turn it is; where either is not so, the result's text says the images were not shown. An orchestrator with tools of its own receives the image in the relay's tool result, where image attachment is open to the person; where it is closed, that orchestrator's own ways to open an image show none in that person's turn (AGH-I30), a page of a PDF counted as an image
  - an image over 3.75MB (5MB in base64) or 8,000 pixels a side is shown as a smaller copy: at most 3,000 pixels a side, upright as its EXIF says, of an animation the first frame. The model is told that it is a copy, from what size to what, beside the image and in the command's output; the person is told as they attach it. The file itself is never changed
  - of one tool result at most 3 images are shown; its format is read from its bytes, not from the name the server gave, and one that is none of those formats, or too large and unreadable, is left out. The result's text says how many were left out and which are smaller copies
  - a turn of the self-run loop carries at most 20 shown images and 12MB of them. Past the size, every image but the newest is first made small enough for twenty to fit, and the model is told; past the count, or where that was not enough, the oldest become placeholders until at most half of both is left, the newest image always staying. A compaction within the turn carries over the newest 10, and those count toward both limits; past either they leave with no placeholder
  - an image lives only in that turn: the record keeps only a placeholder line, and the next turn starts from the placeholder
- **See**: SBX-C1 · SBX-I11 · CW-I20 · LLM-I20 · AGH-I40
- **Why**: a missing capability should show as a missing option, not as a refusal after the person attached several screenshots; the floor is by role as quvi-data's Chat UI floor is, and quring's roles are those of the person's account; a model that drew a page to check its own work is told to keep such working files out of `outputs/`, and must be able to look at them there; some providers take only text in a tool result; an image kept in the record would be sent again on every later call. Closing image attachment is how a deployment keeps personal data in images away from the model, since the text inside an image passes no text check, so it closes `view` too — closing only the composer would leave another way in, and so would a tool's result. A server whose result is a picture — a screenshot, a drawn chart — is of no use to a model that reads only the picture's size. A turn that looks at a screen after every step resends every earlier picture with each call, and a request over the provider's size limit (the narrowest is 20MB, the text and the base64 of the images counted) fails every later call of that turn; bytes that are not the named format fail the whole request in the same way. The counts 3, 20 and 10 are arbitrary (ADR [t4vq9s](../adr/t4vq9s-an-image-in-an-mcp-tool-result-is-shown-to-the-model.md)).

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/runtime/tool/BashTool.java` · `quvi-agent/src/main/java/com/daquv/quviagent/sandbox/ContainerExecutor.java`
- **Tests**: none
<!-- /generated -->

#### SBX-I10 · The files a message brings stay with it, and one the turn cannot use is told to the person
- **Applies to**: a message with attachments, whether it starts a turn or joins the running one, on a deployment with or without a workspace
- **Rule**:
  - a message carries the names of the workspace files the person attached to it, and the record shows them under the message; the model receives what the person wrote and, with it, the names of those files. A message that joins a running turn carries them as well (AGH-C5): files uploaded after the turn began are put where the turn can read them before its words are, and they stay with their words while these wait and when they open the next turn. A message that calls the agent in a room between people is the exception: with attachments it is refused while a turn runs there (`workflow.running`), and the screen keeps both
  - an attachment the turn cannot use is told to the person as a warning line in the turn: all of them at once when the deployment has no workspace, and each one that is not in the workspace the turn sees (another participant's turn sees none, SBX-I8)
  - the turn's prompt names the uploaded files to the model. A message names its own files after its words when it joins a running turn, whose prompt already stands, and always for an orchestrator that takes only text; the conversation shows them as chips, never as words
  - the composer's chips are what the next message carries, as in a general chat: sending a message takes them out of the input and they stand under that message, a reopened conversation puts none in the input, and a file a message carried stays in the conversation (the agent reads it, the limits count it) until the person takes it out of the conversation; a chip still in the input taken down does the same
  - the list of the conversation's attachments, each with its name and size, is the one place a sent file is taken out of the conversation, and it says that the agent can then no longer read it; the chip under a message only shows and opens the file. The list opens from the menu of a sent file (right click, or a long press), and with the reason when an attachment is refused because a count or total the deployment set is full. No button of its own stands on the screen for it
- **See**: SBX-I8 · SBX-I11 · DOC-I8 · AGH-C5 · AGH-C5e
- **Why**: a person not told that a file went unused believes the answer read it, and one who sent a picture into a running answer was answered as if there were none (2026-12-29); names shown in the message would clutter what the person said. An × on a message's chip reads as taking the file off that message, and finding what fills the limit meant scrolling back through a long conversation. With no limit by default (CW-I21) taking a file out is rare, and a button that is always there would stand for a thing seldom done.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### SBX-I11 · What a person attaches is held to the attachment limits, not the workspace's file limit
- **Applies to**: a file a person uploads to a conversation's workspace
- **Rule**:
  - the limits are CW-I21's, counted over the files the person uploaded to that conversation — not the files the agent made, nor the text drawn from an uploaded document or sheet, nor what was unpacked from an uploaded zip: a zip is one attachment of its own size. The agent alone holds them: the hop in front of it only streams the body, and the screen reads them from the capabilities (SBX-C1)
  - the body goes to disk as it arrives, never whole into memory, and becomes the conversation's file only when all of it came, the limits still hold and the disk keeps its free space (CW-I21); what a broken or stopped upload left is cleared
  - any kind is taken except an extension the deployment refuses (CW-I21), and png, jpg, webp and gif only where image attachment is open to the person, whatever the model takes (CW-I20). One of no known kind counts as a document; the agent reads it with its shell as it reads any file
  - a zip is unpacked into a folder beside it as it arrives, a zip inside it left as it is. Each file in it goes to disk as it is inflated and is held to the attachment's limit for its kind; how many are unpacked and their size together are CW-I21's. A zip the disk has no room to unpack is refused with that reason and nothing of it is kept. The folder goes with the zip: taking the zip down removes it, and a zip put in place of another leaves only what the new one holds. A zip that cannot be opened (locked by a password, broken, not a zip) is refused, and one it would have replaced stays. When a limit on what is unpacked, or a name that cannot be used, left files out, the person is told on attaching it and the agent in its turns
  - a file over a limit or of a refused kind is refused with its name, and nothing of it is kept; the composer refuses it before uploading by the same rule, counting the files the conversation holds — the chips in the input and the ones already carried by a message
  - the workspace's own file limit (10MB at first) holds only for a file that has to stand whole in memory: what a tool writes or reads as a whole. A file that goes through the disk — an attachment, a result coming out of the sandbox — is held to the attachment's limit for its kind and never to less than that one, so with none set a result of any size comes back while the disk has room; one it has no room for stays in the sandbox, and the agent and the person are told
  - text is drawn from a pdf, docx, pptx, hwp, hwpx or xls up to 50MB, and one above 10MB at a time; past that the agent is told why and reads it with programs. Of many files no text could be drawn from, as in a zip of scans, it is told the reason of the first 20 and how many there are
  - a file the list screen puts in the conversation for an import (QAP-C18) is held to neither: it is a `.json` file up to what the import reads, within the workspace's own file limit, and it stands under `outputs/` with the files the agent made
- **See**: SBX-I9 · SBX-I10 · CW-I21 · CNM-I27 (how an attached page opens)
- **Why**: the files stand in the workspace and are read when needed, not put into every prompt, so a limit bounds what a conversation stores rather than what the model reads; a limit counted over the files the agent made would let a long conversation refuse a person's first attachment. Several people sending a video at once must not take the agent's memory. The number of files in a zip has a limit from the start because empty files cost no disk: a small zip of a million of them would hold up every listing of the conversation.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/session/AttachmentLimits.java` · `quvi-agent/src/main/java/com/daquv/quviagent/session/SessionService.java` · `quvi-agent/src/main/java/com/daquv/quviagent/workspace/FileBody.java` · `quvi-agent/src/main/java/com/daquv/quviagent/workspace/SessionWorkspaceService.java` · `quvi-agent/src/main/java/com/daquv/quviagent/workspace/UnpackedZips.java` · `quvi-web/frontend/src/session/chat/attachments.ts` · `quvi-web/src/main/java/com/daquv/quviweb/agent/AgentProxyController.java`
- **Tests**: none
<!-- /generated -->

#### SBX-I12 · Files cross to the sandbox's docker as a stream, never as a host path, and there is one way to do it
- **Applies to**: moving the workspace's files into and out of a conversation's volume in tier `container`
- **Rule**:
  - the agent and the docker may be on different boxes, so no path of the agent's disk is ever given to docker: files go into the volume as a tar over the standard input of a one-shot container that writes the volume, and what the container wrote comes out as a tar over a `docker exec`. The same host's docker takes the same way — there are not two
  - before each command the files that changed on the agent's side go in (a deleted file is removed from the volume), and nothing is sent when nothing changed; after each command what the container wrote or removed under `outputs/` is brought into the workspace — and nothing else of what it wrote, so the tools and caches it keeps in the volume never appear in the workspace, a listing or a download — and the shell's results, `outputs/` listings and downloads read the workspace as in every tier (SBX-I4)
  - what the agent's side changed since the last carry wins over what the container wrote in that time. Where that change was a person's own (CNM-I29), what the container wrote is kept among the earlier versions (SBX-I23) and both the agent and the person are told; a file whose name the workspace would change, or over its file limit, is not brought out and the command's output says so
  - a folder the container's user cannot open never fails the carry: the conversation opens, everything else goes in and comes out, and what was passed over is logged. Under `outputs/` such a folder or file is also told to the agent, on the record of the turn and to the session that handed the work over (SBS-I6), and nothing in it is taken for removed or overwritten while it cannot be seen. A list that could not be read at all is still a failure
  - the carry's memory is the agent's; with none (after a restart, a new container over an old volume) the volume's file list is the start: files already the same size are taken as in step, what the container had written and not yet come out is kept, and what the volume lacks is sent. Where a session's newer result took the place of its earlier one (SBS-I6), the volume may still hold the earlier: those are compared by content, the workspace's goes in, and what the volume held is kept among the earlier versions
  - what comes out is a tar the model's code made: only regular files that were asked for are taken, links and the rest are dropped
  - the person's uploads go in as root-owned read-only files and `outputs/` and the home as the container user's, the volume's root is root-owned and sticky so the container's user can add to it and cannot change what is not its own, and the file list a command's carry reads covers the uploads and `outputs/` only, so what is installed in the volume does not make every command slower
  - an orchestrator inside the wall (SBX-C2) also takes its login files in as a tar before its channel opens and gives them back, with the record of its session, as a tar when the channel closes and at the end of every turn: the account's login state is the account's, kept on the agent's side, and a login file refreshed in the container is not lost. The container holds them in a directory of its volume that no workspace listing shows
- **See**: SBX-I3 · SBX-I4 · SBX-I5
- **Why**: a path means nothing on another box, and giving the volume a host directory would tie the agent to the docker's host and hand the model's box the agent's disk; the agent keeping the workspace is what lets a restart, a stop and a replaced container lose nothing.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/sandbox/ContainerExecutor.java` · `quvi-agent/src/main/java/com/daquv/quviagent/sandbox/Executor.java`
- **Tests**: none
<!-- /generated -->

#### SBX-I13 · Where docker is lives in one setting, its credentials stay out, and an unreachable docker is said in one line
- **Applies to**: the connection to the sandbox's docker, and a call when it cannot be reached
- **Rule**: the address of the docker (the same box's socket, or another box's ssh or TLS tcp) and the directory of its certificates are settings of the deployment (`QUVI_AGENT_SANDBOX_*`), and the docker client sees only those and what it needs to find its daemon. Certificates and keys are files that are read by the docker client alone: their content and the address never appear in a response, a log line or a conversation. When docker cannot be reached or does not answer, the call is refused as "the sandbox is not available right now" with no address, path or docker message, and the model is told to say so to the person in one line.
- **See**: SBX-I1 · SBX-I3
- **Why**: the sandbox is put on another box so that unverified code and the agent do not share one; what the model and the person read and what the logs keep must not become a map of that box.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### SBX-I14 · What a sandbox may reach is a closed list of internal destinations, each one address and one port
- **Applies to**: a container of tier `container` that has a network (SBX-I3), and the wall of the box whose docker runs it
- **Rule**:
  - the list is closed: the tool servers the deployment names (a service of the deployer's own, beside quring, that the container's tools speak to), and the package mirror when the deployment names one. The agent's own API, the database, the data server, any docker daemon or SSH, the cloud's metadata server, another conversation's container, any other internal host and the public internet are not on it, and a destination reaches the list only by a change that names the code that needs it
  - a destination is one internal address and one port, kept in two places that must agree: the deployment tells the sandbox (the network it attaches to, the profile's image or variables name where a tool server is met; the mirror's address) and the wall of the sandbox's box lets that address and port out; the destination's own box admits the sandbox box on that port. A destination the wall does not let out is unreachable whatever the deployment tells the container
  - the agent holds no part of what a tool server does and names none: it starts the container on the network the deployment names and nothing more. A tool server is a listener of its own, apart from the agent's API port, so the one port the wall opens for it carries no other door of the agent
  - the wall is a default deny. The network the deployment names is only where the container attaches; what leaves it is what the wall lets out. A docker on the agent's own box closes the same list with a network that has no way out and holds only the tool servers' listeners
  - where a deployment lets a conversation reach what is not public through its maker's PC (SHL-C10), one more destination joins the list: a listener of its own on the web tier, apart from the console's port, that answers only the path of that network and nothing else, and which the console's port does not answer. A sandbox asks it for one connection at a time with the conversation's token, and the server judges each connection when it is asked for — the token names a conversation that can still run, its switch is on, the address is not public, loopback or link-local, and its maker's app is linked — so a connection that is not allowed is refused in one line of words and a public address never goes through the PC. The container of the standard image reaches that door only through a local proxy it carries: the proxy sends to the door only a connection to an address that is not public and lets every other connection leave directly, and the destinations the wall already opens (the package mirror, the door itself, the names a deployment lists) never go through it. The orchestrator's image carries the same proxy, with or without that door: a connection is offered to the provider's proxy first, and one it does not carry goes the way it would from the standard container. The image itself turns its orchestrator to the local proxy, so an image without one still reaches the provider. A container of a registered profile's image is given no such proxy: a proxy variable in an image that does not carry the proxy would close every connection it makes. Only a program that honours the proxy variables is carried — a tool that opens its own socket is not
  - where a conversation has a remote server (RD-I8), one more destination joins the list: the remote-call door, a listener of its own on the web tier, apart from the console's port, that answers only the remote calls' paths (RD-C2, RD-C3) and nothing else, and which the console's port does not answer. The sandbox's `ssh`, `scp` and `secret` (SBX-I18) ask it with the conversation's token; it refuses a token that does not carry that conversation's remote servers. No path to a server, and no address of one, is ever given to the container
  - for a container whose orchestrator runs inside it (AGH-I30), two destinations join the list. The relay through which the orchestrator meets quring's tools is a listener of its own, apart from the agent's API port, that answers only the relay's path; the agent's API port does not answer that path when the listener is on. The other is one internal address and port that forwards only to the hosts of the orchestrator's model provider — an egress proxy the deployment names, which the container is told as its proxy. It is the way to the provider and no wall of its own: what else the container reaches is what the sandbox's wall lets out, the same for every orchestrator, so a deployment whose wall opens the public internet to its sandboxes opens it to all of them and one whose wall does not opens it to none (ADR w6kt3p)
- **See**: SBX-I3 · SBX-I13 · SBX-C2 · RD-I11
- **Why**: the container runs code the model wrote, so every address it can reach is an address that code can try. Naming each destination as an address and a port in two places keeps a typo or a widened rule in one of them from opening more than the list, and a port of its own for each tool server keeps the agent's API (tokens, issuer, admin) out of reach of the box that runs unverified code. Opening nothing until the code that needs it exists means the wall never holds a hole nobody uses.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/sandbox/quring-net-proxy` · `quvi-agent/src/main/java/com/daquv/quviagent/nativeapp/NetAddresses.java` · `quvi-agent/src/main/java/com/daquv/quviagent/nativeapp/NetRelayAdmission.java` · `quvi-agent/src/main/java/com/daquv/quviagent/nativeapp/NetRelayConfig.java` · `quvi-agent/src/main/java/com/daquv/quviagent/nativeapp/NetRelaySocket.java` · `quvi-agent/src/main/java/com/daquv/quviagent/nativeapp/NetRelayToken.java` · `quvi-agent/src/main/java/com/daquv/quviagent/relay/RelayDoorFilter.java` · `quvi-agent/src/main/java/com/daquv/quviagent/relay/RelayListenerConfig.java` · `quvi-agent/src/main/java/com/daquv/quviagent/remotedir/RemoteCallToken.java` · `quvi-agent/src/main/java/com/daquv/quviagent/sandbox/ContainerArgs.java` · `quvi-agent/src/main/java/com/daquv/quviagent/sandbox/SandboxConfig.java` · `quvi-agent/src/main/java/com/daquv/quviagent/sandbox/SandboxSettings.java` · `quvi-web/src/main/java/com/daquv/quviweb/agent/AgentSocketRelay.java` · `quvi-web/src/main/java/com/daquv/quviweb/agent/NetRelay.java` · `quvi-web/src/main/java/com/daquv/quviweb/agent/NetRelayController.java` · `quvi-web/src/main/java/com/daquv/quviweb/agent/NetRelayListenerConfig.java` · `quvi-web/src/main/java/com/daquv/quviweb/agent/RemoteDoorController.java` · `quvi-web/src/main/java/com/daquv/quviweb/agent/RemoteDoorListenerConfig.java`
- **Tests**: none
<!-- /generated -->

#### SBX-I15 · A conversation's container environment comes from a named profile a System Admin registered, and the standard image stays minimal
- **Applies to**: the image and environment variables of a conversation's container in tier `container`, and the standard image
- **If all**:
  - a System Admin has registered a profile: a name, an image reference and plain environment variables, some of them only where the deployment names a package mirror
  - the person who made the conversation has picked that profile by name
- **Then**: make the conversation's container from the profile's image with its variables; a mirror variable's `{mirror}` and `{mirrorHost}` are the deployment's mirror address and host. A change to the profile, a change of pick or deleting the profile replaces the container at the conversation's next call and keeps the volume (SBX-I5).
- **Otherwise**: make the container from the deployment's standard image with no profile variables.
- **Rules that hold either way**:
  - only a System Admin registers, changes or deletes a profile; the screen and the conversation's settings tool use the same service and the same door
  - an image reference starts with a letter or digit and no variable may take the name of what the agent sets (the workspace, the docker client, the product's own); a refused value is never partly saved
  - a profile's values are plain text that the sandbox's code can read, so no secret is put in one
  - the standard image carries the common tools every deployment needs and no language toolchain and no company's name; a toolchain reaches the sandbox only as a profile's image, which the deployer builds and keeps
  - the image of a profile holds a shell, `tar`, `find` and `timeout`, which the agent's calls rely on
  - a conversation whose orchestrator runs inside the container (AGH-I30) keeps the orchestrator's image, which carries the standard image's tools and commands, and takes the profile's variables only: its shell is given what the standard container's is — those variables, the mirror, the remote-call door, the network through the PC — except a name that decides how the orchestrator itself runs, which provider it reaches or whose account it speaks with. A toolchain that is only in a profile's image is not in that container; a deployment that needs one there builds it on the orchestrator's image, and that image lists the names of the variables its commands read, so they reach the shell of every orchestrator as the image's variables reach the standard container's. A deployment whose standard image carries tools of its own gives the orchestrator's image the same ones: a person's `git` or company command does not depend on which orchestrator they picked. A profile changed under a live session takes effect when the session is next opened, before the next turn
- **See**: SBX-I3 · SBX-I5 · SBX-I14
- **Why**: quring is delivered to many customers, so what one company's code work needs must not be in the image all of them run; a profile lets each deployment keep its own toolchains while the wall and the files stay the same, and a variable the agent owns must not be redirected by a value a person can type.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/areas/settings/SandboxProfilesArea.java` · `quvi-agent/src/main/java/com/daquv/quviagent/sandbox/ContainerExecutor.java` · `quvi-agent/src/main/java/com/daquv/quviagent/sandbox/SandboxEnvironment.java` · `quvi-agent/src/main/java/com/daquv/quviagent/sandbox/SandboxProfiles.java` · `quvi-agent/src/main/java/com/daquv/quviagent/sandbox/SandboxProfilesController.java`
- **Tests**: none
<!-- /generated -->

#### SBX-I16 · A file moves between a tool server and the workspace only in its owner's turn, by reference, and never through the model
- **Applies to**: a file a tool's result links to as a resource, and a workspace file named in a tool's argument
- **Rule**:
  - in a turn the workspace's owner started (SBX-I8), each file a tool's result links to is read from the same server with that person's own grant and put under `outputs/`, beside a file of the same name as `name (2).ext`, at most 20 files a call; it is held to the workspace's file limit, not the attachment limits (SBX-I11). The model is told the file's name and size, never its bytes. In any other turn nothing is read
  - a file that is not brought in — the server refuses it, it is over the limit, or the turn has no workspace of its own — is told to the person in one line that names it, and nothing of it is kept
  - a tool argument that the server's input schema declares as a base64 string takes `workspace:<path>` of a workspace file, and the gate puts the file's bytes there on the way to the server, in the owner's turn only. The same text anywhere else is the model's own and goes as written. A missing file, a file over the limit, or a turn that is not the owner's is refused to the model with the server not called
  - the bytes are in no record: the model's text, the conversation's record, a log line and an Audit Log line carry names and sizes only, and the card asked before the call the sha256 too (QRG-I4)
  - the rule names no tool and no server — a server meets it by what it declares, a resource link in its result and a base64 string in its input schema
- **See**: SBX-I8 · SBX-I11 · DL-I14
- **Why**: a turn reads data with the permissions of the person who started it, so only that person's turn may put what a tool made into the workspace or send out what the workspace holds (SBX-I8). A file that passes through the model is cut at what a model can write and costs its length in tokens, so the file crosses between the agent and the server and the model carries only a name. The company's own tools are servers beside quring, not code in it, so the way files meet them is the one the protocol and the schema already give.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/adapter/nativeloop/NativeLoopAdapter.java` · `quvi-agent/src/main/java/com/daquv/quviagent/relay/FileArguments.java` · `quvi-agent/src/main/java/com/daquv/quviagent/relay/ToolGate.java` · `quvi-agent/src/main/java/com/daquv/quviagent/relay/WorkspaceToolFiles.java` · `quvi-agent/src/main/java/com/daquv/quviagent/session/OrchestratorToolFiles.java`
- **Tests**: none
<!-- /generated -->

#### SBX-I17 · A command's time limit belongs to its shell: the interpreter's is short and fixed, the container's follows the tool-call limit
- **Applies to**: the time one `Bash` call may run, in tier `none` and tier `container`
- **Rule**:
  - tier `none` runs the model's script inside the agent's own JVM, so its short fixed limit is the isolation there and the model cannot change it
  - tier `container` has its own wall (memory, CPU, process count and network, SBX-I3), so a command there follows the turn's configured tool-call time limit (`llm-loop-tuning.toolTimeoutSeconds`): when the limit is positive, a command runs up to that limit less the share kept for the timeout line and for bringing `outputs/` out (SBX-I12), and the model may ask for less with an optional argument and never for more; when the limit is 0 (unlimited), there is no default limit and the model may still pass an optional argument to cap a command. The tool description states the argument and the maximum (or that there is no default limit), because its reader cannot see the code
  - a command that reaches its limit is killed, exits 124 and its output ends with a line saying it timed out after that many seconds, so a timeout is never mistaken for the command's own failure
  - a command whose call a person stops, or whose turn is cancelled, is killed inside the container too, whatever its limit — an unlimited command has nothing else that ends it
  - the write and read-size ceilings of the interpreter's limits are the interpreter's alone: the container's writes are held by the volume and by `outputs/`'s per-file limit when it comes out (SBX-I12)
- **See**: SBX-I3 · SBX-I12 · SBX-A1
- **Why**: a build, a dependency download or a large clone takes minutes, and the interpreter's few seconds are there to keep a shared JVM safe, which a container's own wall already does for the container.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/runtime/tool/BashTool.java` · `quvi-agent/src/main/java/com/daquv/quviagent/sandbox/ContainerExecutor.java`
- **Tests**: none
<!-- /generated -->

#### SBX-I18 · The standard image and the orchestrator's image carry quring's own `ssh`, `scp` and `secret`, and no OpenSSH
- **Applies to**: the sandbox's standard image and the orchestrator's image, and the commands a conversation's agent types to work on a remote server
- **Rule**: both images carry `ssh`, `scp` and `secret` of quring's own in the place of OpenSSH's, and no SSH client, key or agent. Each command makes one call through the remote-call door (SBX-I14) with the conversation's token and waits for its outcome, as RD-I11 and RD-C2 say; with no remote server in the conversation they say how a person attaches one. A container of a registered profile's image carries them only if its image does; without them the agent has no remote server commands, and a real `ssh` in such an image reaches nothing, since the wall opens no server (SBX-I14).
- **See**: SBX-I14 · SBX-I15 · RD-I11 · RD-I33
- **Why**: the agent works on a server with the commands it already knows, while the path, the account and the credential stay on quring's and the person's side; a real client would need a route and a key where the model's code runs (ADR brad93).

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/sandbox/Dockerfile` · `quvi-agent/sandbox/remote-shim/remote.mjs` · `quvi-agent/sandbox/remote-shim/scp.mjs` · `quvi-agent/sandbox/remote-shim/secret.mjs` · `quvi-agent/sandbox/remote-shim/ssh.mjs`
- **Tests**: none
<!-- /generated -->

#### SBX-I19 · Another person's turn starts in a container where nothing of the last person's runs
- **Applies to**: a conversation in tier `container` whose next turn acts for a person other than the last turn's — a participant, or the conversation's maker for a turn with no person (SBX-C5)
- **Rule**:
  - before that turn starts, the orchestrator's session is closed and the container is stopped, so every process the last person's turns left is gone. The turn's first need of the container starts it again over the same volume. The person is not asked first
  - the turn does not start where the container cannot be said to have stopped; the person is told to send it again
  - the turn begins with one warning line when a command of an earlier turn was still running. The line names no person and no command. Where that cannot be read, the line is written. When the turn is refused after the work was ended, the line waits for the next turn that stands, whoever's it is
  - while a turn runs, one the orchestrator began by itself when a background work ended included, another person's message is refused and joins nothing, whichever orchestrator runs it
  - a turn of the same person changes nothing: background work goes on between the turns of a conversation one person uses
- **Does not cover**: files. The volume stays (SBX-I5), so a git hook, a script or a shell profile the last person left there runs with the next person's standing if that person's turn runs it. Only a container and a volume per person would close that, and a conversation has one of each (SBX-I2)
- **See**: SBX-I2 · SBX-I5 · SBX-C5
- **Why**: what leaves the container goes out as the person of the running turn, or between turns of the last one (SBX-C5), and nothing in the container can prove which person started a process; a process left behind would act as the next person, and its end would open a turn of theirs. Ending every process is the one claim that can be checked; picking out the last person's would miss one that changed its environment or parent (ADR t6wq3p).

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/sandbox/ContainerArgs.java` · `quvi-agent/src/main/java/com/daquv/quviagent/sandbox/ContainerExecutor.java` · `quvi-agent/src/main/java/com/daquv/quviagent/session/SessionService.java` · `quvi-agent/src/main/java/com/daquv/quviagent/store/DbSessionStore.java`
- **Tests**: none
<!-- /generated -->

#### SBX-I20 · A conversation's merge block is off unless turned on, and only a person turns it off
- **Applies to**: a conversation's merge block — the switch a GitHub relay beside quring enforces (SBX-C5)
- **Rule**:
  - every conversation starts with it off
  - the built-in tool `EditMergeBlock` reads it, and turns it on or off behind a write confirmation in that conversation (QRG-I4), only for the person who made the conversation
  - a session the default chat opens from a blocked conversation starts blocked
  - a blocked default chat says nothing to, answers no question of, and asks no question again in, a session that is not blocked
  - a trigger's switch: PTG-I22
- **See**: SBX-C5 · PTG-I22 · QRG-I4 · QRG-I8
- **Why**: a limit a person cannot change from the conversation makes them leave it, so the merge block is the conversation's and off until wanted (ADR m4r7qd). A block that the blocked agent could lift, or walk around by handing the merge to another conversation, would hold nothing.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/session/EditMergeBlockTool.java` · `quvi-agent/src/main/java/com/daquv/quviagent/session/SubSessions.java` · `quvi-agent/src/main/java/com/daquv/quviagent/store/SessionMergeBlocks.java`
- **Tests**: none
<!-- /generated -->

#### SBX-I21 · A person's document is turned into pages in a container of its own that reaches nothing
- **Applies to**: turning a Word (docx, doc, rtf) or PowerPoint (pptx, ppt) file into a PDF for the screen, and working out the formulas of a workbook saved without their values (CNM-I27), in tier `container`
- **Rule**:
  - each document gets a new container of the standard image that is removed when it ends. It has no network, a read-only root, no capability, no volume and no host path; the file goes in on standard input and the result comes out on standard output. It is never the conversation's own container
  - macros are off, and a link the document carries is not followed
  - which of those formats a file is follows from its bytes, not its extension, and the converter is told to read it as that one alone
  - memory, time and how many run at once are the deployment's settings (`quvi.agent.preview`). Past them the document is refused as too heavy, or as busy
  - the image carries fonts that may be given on, and for the ones office files ask for most that may not (Malgun Gothic, Calibri, Cambria, Arial, Times New Roman, Courier New) one of the same widths, so lines break where they did. Where there is none of the same widths, a Korean serif font is drawn in a serif one and any other in a gothic one, with the Korean shapes. The person is told which fonts were missing, except of a doc, rtf or ppt. The image itself says so, so the pages a person sees and those the agent makes in the conversation's container look alike. A font a customer has bought is added by the deployment, in an image made from the standard one (`QUVI_AGENT_SANDBOX_IMAGE`)
  - in tier `none` nothing is converted and no container runtime is called: the text the agent draws from a docx or pptx is shown instead, and of a doc, rtf or ppt, from which it draws none, that this server cannot show it (SBX-I1)
- **See**: CNM-I27 · SBX-I1 · SBX-I12
- **Why**: the parser of an office format is large and the file may be anybody's; run in the agent, a flaw in it would hold every conversation's files and keys. The standard image already carries the converter and Korean fonts, so a closed network installs nothing more. In a font of other widths a line that fitted wraps and a slide overflows its box, and the reader takes that for the author's mistake; a Windows font may not be put on a server.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/sandbox/ContainerArgs.java` · `quvi-agent/src/main/java/com/daquv/quviagent/sandbox/ContainerDocumentConverter.java` · `quvi-agent/src/main/resources/sandbox/convert-document.sh`
- **Tests**: none
<!-- /generated -->

#### SBX-I22 · A document a person uploads is read as text drawn beside it, the same in every tier
- **Applies to**: a pdf, docx, pptx, hwp or hwpx, an xlsx or xls, and an eml or msg, in a conversation's workspace outside `outputs/`
- **Rule**:
  - before the agent's shell runs, each such file not yet drawn, or replaced since, is drawn into text beside it: a document as `<file>.md`, a workbook as one `<file>.<sheet>.csv` per sheet. A mail is drawn as its head and body, and each file that came with it is put beside it as `<file>.<its name>` and drawn in turn, a mail inside a mail down to the fourth. The agent's own process draws it, so tier `none` and tier `container` read the same text
  - of a Hangul document the paragraphs, tables, headers and footers, footnotes and endnotes, text boxes and equations are drawn, a table as a markdown table: a merged cell's text stands once, at its top left, and the cells it covers stay empty, so a column keeps its place; a one-cell table is its content; a table inside a cell is one line per row of that cell. Pictures, automatic numbers and the master page are not drawn. The same document saved as hwp and as hwpx gives the same text
  - what a Hangul file is follows from its bytes, not from which of the two extensions it carries
  - a file that cannot be drawn is told to the agent once, by name and with its reason, and leaves no text: one locked by a password, one made for distribution, one under DRM, one saved by Hangul 97 or older, a broken one, one with no text, one over the limits
  - what a file inflates to and how much text it yields are both capped while it is read; a file past a cap is refused, never given in part as if it were whole
- **See**: SBX-I4 · SBX-I11
- **Why**: a model cannot read these files, and a partial or empty text it takes for the document is worse than a reason it can pass on.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/workspace/WorkspaceExtracts.java` · `quvi-agent/src/main/java/com/daquv/quviagent/workspace/fileextract/FileTextExtractor.java` · `quvi-agent/src/main/java/com/daquv/quviagent/workspace/fileextract/HangulMarkdown.java` · `quvi-agent/src/main/java/com/daquv/quviagent/workspace/fileextract/HwpTextExtractor.java` · `quvi-agent/src/main/java/com/daquv/quviagent/workspace/fileextract/HwpxTextExtractor.java`
- **Tests**: none
<!-- /generated -->

#### SBX-I23 · Changing a file keeps the version that stood before the turn, and one place holds them
- **Applies to**: a file under `outputs/` that a turn, or a result another session gives again (SBS-I6), gives new content, in every tier and whichever orchestrator runs
- **Rule**:
  - the first change a turn makes to a file that stood before it keeps what stood there, with the time it was written. Later changes in the same turn keep nothing more, and a file made in the turn keeps none of its drafts. New content equal to what stands keeps nothing
  - a person who saves by hand (CNM-I29) is counted apart from the turn: saves one after another keep only what stood before the first of them, until a turn begins; and where the agent and the person write over each other, even within one turn, what is written over is kept
  - it is kept in the folder `earlier versions` of the top folder the file stands in, numbered, a higher number being later; a number is not used again while a later one stands
  - where it cannot be kept, the file is not changed
  - versions are not removed on their own: a deployment may set how many of each file stay, the oldest going first, and the default is no limit. They go with the conversation's files (SBX-I8)
  - the agent tells a person which there are, opens one in the Canvas (CW-I26) and goes back to one by copying it over the file, which is a change like any other and so keeps what stood there
  - a version is not a result: no card stands for it under the answer, it goes into no app saved from the folder, and it does not cross to another session
- **Does not cover**: a file that is removed, or renamed inside a container, where a rename is a removal and a new file. What stood there is not kept
- **See**: SBX-I4 · SBX-I12 · SBS-I6 · CW-I26 · QAP-C6 · CNM-I29
- **Why**: a person who asks for a change must be able to say "the one before was better", as they can for an app (QAP-C6), and must not have to have asked for a copy first. A version for every write would bury the one they mean among drafts nobody saw; two stores of versions would give two answers to which came before.

<!-- generated: spec-links — do not edit -->
- **Code**: `SessionWorkspaceService` · `WorkspaceShellFs`
- **Tests**: none
<!-- /generated -->

#### SBX-I24 · A row or column is put into a workbook with everything that points past it moved along
- **Applies to**: `insert` of the tool that writes a file, over an `.xlsx` template, in every tier and whichever orchestrator runs
- **Rule**:
  - the place is a row number or a column letter of the template as it is, also when one call puts in several; the new ones come before it. `cells` and `placements` of the same call name addresses as they are afterwards
  - what names an address of that sheet, from any sheet, names the same cells afterwards: formulas, defined names, print areas, merged cells, conditional formats, validations, filters, tables, charts, pictures and shapes, sparklines, comments, links, page breaks, frozen panes and the source of a pivot table. What the file holds and this does not read stays as it was
  - new cells take the formatting of the row or column before them, and a formula only where the one before and the one after are the same formula carried along. A column put into a table is a column of the table, with a name of its own
  - a range that ends right before the new cells takes them in when what reads it stands after them, as a total does; a formula standing before them keeps its range, as a running total does. The answer lists the formulas filled, the ranges taken wider and the ranges left as they were, and says how many when it lists only some
  - where one formula runs on through the place, the one right after the new cells reads the last of them wherever it read the line before, as a running balance does; an address fixed with `$` stays. Any other formula after them on that sheet that still reads a line before whose formula was carried on, or its own cell in the line before, keeps its address. The answer lists both
  - a place inside an array formula or a pivot table, a column inside a table filled by a query, a place that would push cells off the sheet, and new cells past the number `placements` may fill in one call are refused with the reason, and nothing is written
  - `cells`, over a template or over the `sheets` of a new workbook in the same call, writes a formula only where `formula` is given; a text that begins with `=` stays text, in `sheets` too
- **Does not cover**: removing or moving rows and columns; an address built in a text (`INDIRECT`) or in a macro; a range over several sheets (`Jan:Dec!B2`), which stays as it is
- **See**: SBX-I4 · SBX-I22 · SBX-I23
- **Why**: a monthly form grows by a row or a column, and a person who asks for one expects the total, the chart and the rules to know of it. The usual script libraries move the cells and leave the rest, and the file then opens without an error and shows a wrong total. Excel itself does not widen a range at its end, so what was widened is said and not left to be found.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/runtime/tool/WriteFileTool.java` · `quvi-agent/src/main/java/com/daquv/quviagent/workspace/SheetRefs.java` · `quvi-agent/src/main/java/com/daquv/quviagent/workspace/WorkbookInserts.java` · `quvi-agent/src/main/java/com/daquv/quviagent/workspace/WorkspaceTemplateFiller.java`
- **Tests**: none
<!-- /generated -->

#### SBX-I25 · A row, a column or one cell of a table in a document is changed by naming a cell's text
- **Applies to**: `tableEdits` of the tool that writes a file, over a `.docx`, `.pptx` or `.hwpx` template, in every tier and whichever orchestrator runs
- **Rule**:
  - a place is a table cell whose whole text is the one given, and steps right and down from it, so an empty cell is reached from its label. Text that several cells hold needs saying which one; text that no cell holds is refused with how the tables begin
  - every place is found in the template as it is, before anything changes. `replacements` of the same call change the template's text and not the text `tableEdits` writes
  - a new row or column takes the formatting of the one beside it, and of the body when it comes right after a heading row. The table keeps its width. Edits are done in order: a new line has as many texts as the table has by then, and several put in at one place stand in the order given
  - a merged cell that runs through the place grows by the new row or column, and a text for a place it covers is refused. A row put in after a merged cell comes after all the rows it covers. A column beside a cell merged over several rows is merged alike when only the first of those rows has a text
  - a line put in after the last one of a merged group joins the group where its text for that place is empty, and stands beside it where a text is given; the answer lists the groups that grew this way. The merged cell that names the place does not grow
  - nothing in the document is recalculated. A slide's table that now ends below its slide is said, with by how much
  - a cell that holds a picture or a table is not written over, and one refused edit leaves nothing written
- **Does not cover**: removing or moving rows and columns; a table inside a text box of a Word document; how a Hangul document breaks into pages after the change, which is worked out when it is opened; a chart beside the table, which keeps its own data
- **See**: SBX-I4 · SBX-I22 · SBX-I23 · SBX-I24
- **Why**: a person asks for one more month or one more line in a report made elsewhere, and the text drawn from it is all the agent sees where no shell runs programs. Table numbers cannot be read off that text, a cell's text can.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/runtime/tool/WriteFileTool.java` · `quvi-agent/src/main/java/com/daquv/quviagent/workspace/DocxTableEdits.java` · `quvi-agent/src/main/java/com/daquv/quviagent/workspace/SlideTableEdits.java` · `quvi-agent/src/main/java/com/daquv/quviagent/workspace/TableEdits.java`
- **Tests**: none
<!-- /generated -->

#### SBX-I26 · A PDF form is filled so that what was written is seen everywhere
- **Applies to**: a `.pdf` given as the template to the tool that writes a file, and the text extracted from a `.pdf`, in every tier and whichever orchestrator runs
- **Rule**:
  - where the form has fields, `fields` writes them by name. The look of each is drawn into the file, not left to the viewer. A text the field's own font cannot show is drawn with a font that comes with the agent, of which only the written letters go into the file. The field keeps its own font setting for whoever types into it next
  - the extracted text lists the fields: name, kind, value, what each takes, page, and the words beside it
  - where the form is only lines and text, `tableEdits` with `set_cell` writes into a blank cell of a table drawn with lines, found from the text of another cell as in SBX-I25. White space in that text does not count. The text is wrapped and made smaller to stay inside the cell, and refused when it cannot
  - text the PDF already has is never replaced, and rows and columns are not put in
  - a form that is protected or digitally signed is refused and not opened up. One refused edit leaves nothing written
  - no script of the form runs: total fields left as they were are listed, and so are fields too small to show their text
- **Does not cover**: blanks marked by an underline or brackets and not by a cell; pages turned sideways; pictures and signatures
- **See**: SBX-I4 · SBX-I25
- **Why**: a form's fields usually name a font without Korean, and a value left to the viewer to draw showed as an empty field (measured 2026-12-26). Of 46 public Korean PDFs looked at, none had a field (2026-12-27): lines are what most forms are made of.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/runtime/tool/WriteFileTool.java` · `quvi-agent/src/main/java/com/daquv/quviagent/workspace/PdfCells.java` · `quvi-agent/src/main/java/com/daquv/quviagent/workspace/PdfForms.java` · `quvi-agent/src/main/java/com/daquv/quviagent/workspace/WorkspaceExtracts.java`
- **Tests**: none
<!-- /generated -->

#### SBX-I27 · A whiteboard is changed shape by shape, on the file as it stands
- **Applies to**: an `.excalidraw` file the tool that writes a file makes or changes, and the tool that looks at the Canvas, whichever orchestrator runs
- **Rule**:
  - the agent names shapes with what is new, changed or removed (`shapes`). Every shape and every property not named stays as it is, what this service does not know of included
  - reading the file and writing it is one step that a person's save cannot come between, so a call never writes over what a person saved (CNM-I29)
  - what belongs together moves together: a label follows its shape, a joined arrow follows both its ends, and a removed shape takes its label along and leaves its arrows loose
  - an attached whiteboard is changed only as a copy under `outputs/` (`template`), and never over a result that already stands there
  - one shape that cannot be drawn as asked is refused by its place in the call, and nothing is written
  - a look at a whiteboard returns its shapes with their ids, read from the saved file, and the picture the person's browser draws of it. Without that browser, or for a model that takes no images, the shapes come alone and the answer says why there is no picture
- **Does not cover**: how wide a word is in the fonts of the whiteboard, which the server estimates and the browser corrects; pictures placed on a whiteboard
- **See**: CNM-I29 · SBX-I4 · SBX-I23 · CW-I26
- **Why**: a drawing of fifty shapes is tens of thousands of characters of JSON. A model that writes them all again to change one colour is slow, drops properties, and writes over what the person drew meanwhile. Shapes placed by numbers alone come out overlapped, so the agent has to see the picture (ADR [k7wbx3](../adr/k7wbx3-a-whiteboard-is-an-excalidraw-file-merged-shape-by-shape.md)).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### SBX-I28 · A file the agent keeps to manage a conversation stays with it and is not attached
- **Applies to**: a file under `outputs/working-notes/` — a to-do list, progress notes, a work log — in every tier and whichever orchestrator runs
- **Rule**:
  - it is kept as a result file is: written in every tier, carried by SBX-I12, there after a restart and after the conversation is summarized, and gone when the conversation's files go (CFL-I6)
  - it is not a result: no card stands for it under the answer when a turn makes or changes it, and it does not cross to another session. The shell still tells the agent that it changed
  - the agent is told to keep such files there, also when the person asked for one to be kept, and to say in the answer, whenever it changes one, what changed and in a few lines how it stands
  - the folder decides, never the file's name or format: what the person wants as a file goes under `outputs/` itself and is attached. A person who asks for a note gets a copy there, which is a result like any other
- **Does not cover**: a note the agent writes elsewhere under `outputs/`, which is attached as a result is. Whether the agent follows what it is told is the model's
- **See**: SBX-I4 · SBX-I12 · SBX-I23 · AGH-I37 · CFL-I6
- **Why**: a to-do list gains a line at almost every turn, and a card each time buried the results the person did ask for while its content stood behind a click. Only the agent knows whether it writes a file for itself or for the person, and the folder is how it says so; a rule by name or extension would hide the Markdown a person asked for (ADR [b5jgva](../adr/b5jgva-the-agents-own-notes-stand-in-one-folder-that-is-not-attached.md)).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### SBX-I29 · A Hangul document is changed as an .hwpx, and only where it was asked
- **Applies to**: `replacements` and `tableEdits` of the tool that writes a file, over an `.hwpx` template, in every tier; and `hwp2hwpx` in the container of tier `container`
- **Rule**:
  - the parts of the document that hold no changed text, its pictures and styles among them, are carried over byte for byte. A changed text keeps the look of the text it replaces, also where it runs over pieces of different looks
  - the line positions the document carries for a changed paragraph, and for what encloses it, are taken out, so the program that opens it lays the lines out again
  - a document locked with a password, or past the limits it is read under, is refused with the reason
  - an `.hwp` is not written. In tier `container` the agent makes an `.hwpx` of it with `hwp2hwpx`, which leaves the `.hwp` as it was and lists what it could not carry over; the agent says so to the person. Elsewhere the agent asks for a copy saved as `.hwpx`
- **Does not cover**: a Hangul document made from nothing; pictures, headings' automatic numbers and page layout
- **See**: SBX-I4 · SBX-I22 · SBX-I23 · SBX-I25 · CNM-I27
- **Why**: official forms come as Hangul documents and are given back as such. Written anew from their text they lose the form; with old line positions left under new text, letters are drawn over each other. The `.hwp` format is binary, and no writer for it can be trusted with somebody's document.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

## 4. Contracts

#### SBX-C1 · The capabilities carry the tier and the shell
- **Applies to**: the answer to the capabilities request
- **Rule**: `sandbox.tier` is `none`, `container` or `pod`; `features.attachments` is true exactly when the conversation face gives a session a workspace (SBX-I8); `features.shell` is `interpreter` or `process` (absent when the session has no shell) and `features.codeExecution` is true only for a tier that can run programs. `features.imageInput` is true only with a workspace, image attachment open to the person asking (SBX-I9) and the model already known to take images, read without waiting; it speaks for the deployment's default orchestrator, and each entry of `orchestrator.available` carries its own `imageInput`, which the composer goes by in a conversation that orchestrator runs; `features.imageAttachments` is true with a workspace and image attachment open to the person asking, whatever the model takes; `features.dictation` is present only where dictation stands, with the cap of one recording only where the deployment set one (AGH-I28); `features.attachmentLimits` is present only with a workspace and says the limits the server holds an attachment to (SBX-I11), a limit that does not exist left out, with the largest file the disk has room for now. The network features are not the sandbox's — it has no network, and a search or fetch is a tool of the agent: `features.network.search` is true only when the deployment turned the agent's web search on, and `fetch` stays false while the agent has no fetch tool.
- **See**: SBX-I7 · SBX-I9 · SBX-I11 · AGH-I28
- **Why**: the screen decides what to show from these values, and they must be what the deployment does.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/session/SessionCapabilities.java` · `quvi-web/frontend/src/session/api.ts`
- **Tests**: none
<!-- /generated -->

#### SBX-C2 · An orchestrator's channel runs inside the container over a standard-input and standard-output exec
- **Applies to**: the channel process of an orchestrator adapter in tier `container`
- **Rule**: the channel process is started inside the conversation's container by an exec whose standard input and output are the channel's lines (AGH-C9). Its environment is passed by name, and the value reaches the exec only through the docker client's own environment, never on the argument list; a name that would redirect the docker client is refused. A channel that is open counts as work in the container, so the idle stop leaves the container alone; closing the channel cuts the channel only and leaves the orchestrator session where it is (AGH-C10).
- **See**: AGH-C9 · AGH-C10 · SBX-I3
- **Why**: the adapter sees one shape of channel whether the sidecar is a local process or in a container, and a value on an argument list shows in the host's process list. An orchestrator inside reaches its tool servers and its model provider only by the destinations SBX-I14 lists; the channel carries lines and nothing else.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### SBX-C3 · The shell is an interpreter inside quvi-data, and its world is the session workspace
- **Applies to**: the shell tool `Bash` of the operator tools in tier `none`
- **Rule**:
  - the agent's file work goes through one tool, `Bash`: a shell interpreter written in quvi-data that starts no process,
    reaches no network, environment or host path, and loads no library beyond the JDK. Its commands are the common file
    commands (listing, finding, reading, searching, editing by pattern, sorting, comparing, moving, removing); a command
    it does not have is refused with the list of the ones it has.
  - **its world is this session's workspace.** Every path is relative to the session directory; a path that leaves it,
    a link, and the workspace's own record files do not exist for it. Reads reach the whole session; writes, moves and
    removals reach only `outputs/`, and are refused elsewhere with a reason.
  - **the limits are the isolation.** One call has a time cap, a cap on the text one command handles, a step cap on
    pattern matching — a pattern that would backtrack without end stops at the cap with a reason — and a cap on the bytes
    and files it writes, moved ones included, so a loop cannot fill the shared disk; the call stops before the write
    that would pass it. Without a container, nothing else bounds a call inside the shared JVM.
  - a write is checked as the file tools checked it: the file size cap of the workspace, and syntax errors of a changed
    `.html` or `.js` returned with the call (the file is kept).
  - the MCP surface has no upload channel, so it keeps no session workspace: the file tools stay on its list like every
    operator tool (MSF-C2) and answer that there are no files. A deployment that does not want them listed hides them with
    the surface Tool Policy; no list in code narrows the surface.
- **See**: SBX-C4 · SBX-I1 · SBX-I4 · SBX-A1
- **Why**: one shell replaces a growing set of per-verb file tools (list, read with an offset, find, edit one string, move,
  delete) with the commands models already know, and a tool argument added per verb is the pattern it replaces (ADR
  z3n8qe). The container sandbox that once ran a real shell was removed for its cost (ADR x8k3vn); an interpreter whose
  only world is the workspace needs no container.

<!-- generated: spec-links — do not edit -->
- **Code**: `BashHandler` · `WorkspaceShellFs`
- **Tests**: `ScriptSyntaxFeedbackTest` · `ShellIsolationTest` · `ShellLimitsTest` · `WorkspaceFileToolsTest`
<!-- /generated -->

#### SBX-C4 · One shell call returns a share of the read window, and no character is out of reach
- **Applies to**: reading workspace files
- **Rule**: one call's output is a share of the deployment's read window, not a row or character count. Output past it is
  cut at the end with the full length stated, so a cut is never read as the whole; the agent reaches the rest by
  narrowing the command (a line range, a byte offset, a pattern), which reaches any character. Reading a whole file is
  for judging the whole file; to change one place, the agent finds it and reads only around it.
- **See**: SBX-C3 · DOC-C3
- **Why**: what is being limited is the amount in the conversation. quvi-data calls no model, so it cannot ask a model's
  window; the deployment sets one read window, kept small because a window larger than the real one only adds round trips
  of reading on, while a smaller one lets a read overflow the conversation. A file larger than the window used to be read
  from its start to its end before one place in it could change, each read filling a quarter of the window, until the
  conversation overflowed (#9851). Same approach: DOC-C3.

<!-- generated: spec-links — do not edit -->
- **Code**: `BashHandler` · `ReadBudget`
- **Tests**: `WorkspaceFileToolsTest`
<!-- /generated -->

#### SBX-C5 · A service beside quring asks who is asking in a sandbox container's conversation, and which conversation holds an address, in two read-only calls
- **Applies to**: `GET /internal/sessions/{id}` and `GET /internal/sandboxes?address=` on quring-agent — the calls a service the deployer attached beside quring makes, the first with the conversation id its sandbox container carries as a label, the second where it cannot read the engine's container list (it runs outside the sandbox VM) with the container's IP
- **Rule**:
  - both calls carry `Authorization: Bearer <the deployment's secret>`, one secret for both; `401` for a missing or different secret
  - `/internal/sessions/{id}` answers `200 {"active": <bool>, "owner": {"email": <string or null>}, "mergeBlocked": <bool>}`, `404` for no such conversation (or one removed whole by retention) and `410` for one a person deleted. A conversation that has ended answers `200` with `active:false`. `mergeBlocked` is the conversation's merge block as it is now (SBX-I20). The answer holds nothing else — no content, participant or record
  - `owner` is the person who started the turn now running, not the one who made the conversation: a turn has one person (another person's message to a conversation whose turn someone else started is refused, not joined), so a turn started by a participant is that participant's. A turn with no person (one a trigger started) is the conversation's maker's. With no turn running, what still runs in the container is what the last turn's person left there (SBX-I19), so `owner` is that person. `email` is null when the container was cleared for another person after that turn and the next turn is not recorded yet, when that person has left the conversation or their account is not active, when the conversation has had no turn, and when it has ended. `email` is that person's account key when it is an email, which is what a person signed in through the IdP is (PID-I2), and null for an account whose key is not one
  - `/internal/sandboxes?address=<IP>` answers `200 {"conversation": <id>}` for the one running sandbox container that holds that address on any of its networks, and `404` for none — including an address two containers hold, which is never answered with either. An `address` that is not an IP is `400` (no name is ever resolved) and a sandbox runtime that does not answer is `503`, never a `404`. Only the containers of the docker this deployment uses are seen, so where instances do not share docker (SBX-I6) the answer is the asked instance's; a deployment without the container tier has none to find (`404`)
  - an answer may come from a list of containers read up to 10 seconds earlier, but never from one read before the asked instance last started, stopped or removed a container, or while it is doing so or cannot tell whether it did — an address passes to another conversation only when a container starts, so a call never goes out under the conversation that held the address before. Where instances share docker, one does not see the other's starts, so each call reads the list
  - the calls write nothing. The secret comes from the deployment's setting and is compared in constant time; with no secret set neither path exists (`404` whatever is sent); it is in no log line, answer or Audit Log line
  - the door is for services beside quring, not for the public: quring-web forwards no path under `/internal/`, and a path holding `.` or `..` segments or path parameters is refused at quring-web, since the agent would resolve them into one that it does not forward
  - the contract names no service and no deployer: a service meets it by the label, the address and the secret
- **See**: SBX-I8 · SBX-I2 · SBX-I6 · DEP-D20 · PID-I2
- **Why**: a tool server beside quring must act for the person who is asking now — in a conversation of several people a call made for one must never go out under another's name — and only quring knows who started the running turn, or whose work goes on after it (ADR h7rk3w); a service that runs outside the sandbox VM cannot read the engine's container list, but quring made the containers and reaches that docker, so it answers by address. Nothing quring holds about a person beyond the email leaves with the answer. Quring keeps to two general contracts rather than a call per deployer's service (the product is delivered to customers, not to one company).

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/sandbox/DockerSandboxAddresses.java` · `quvi-agent/src/main/java/com/daquv/quviagent/session/InternalDoorKey.java` · `quvi-agent/src/main/java/com/daquv/quviagent/session/SandboxAddressController.java` · `quvi-agent/src/main/java/com/daquv/quviagent/session/SessionOwnerController.java` · `quvi-agent/src/main/java/com/daquv/quviagent/store/DbSessionOwners.java` · `quvi-web/src/main/java/com/daquv/quviweb/agent/AgentProxy.java`
- **Tests**: none
<!-- /generated -->

## 5. Intended asymmetries

#### SBX-A1 · Tier `none` runs no program and tier `container` runs a real shell
- **Applies to**: the shell of each tier
- **Rule**: the same tool name runs two different shells: the interpreter accepts a fixed set of commands and refuses the rest, and the container's shell runs any program the image holds. Both keep SBX-I4; the difference is announced in the tool description (SBX-I7).
- **Why**: a deployment without containers still needs file work, and a deployment with them should not be held to the interpreter's list.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

## 6. Out of scope

- **A code-execution tool of its own** (running python as a tool, charts): the tier gives the shell and the isolation; a tool on top of them is another change.
- **Tier `pod`**: a pod per conversation, its controller and its network policy.
- **Web search and fetch**: a tool of the agent governed by the deployment's outbound policy; the sandbox gets no network either way.
- **Programs that call tools from code** (programmatic tool calling): none, until every call from the sandbox passes the agent's gate one call at a time.
- **The workspace's files** — upload, zip handling, result chips, the file store: the workspace and the file store, not the executor.
- **The orchestrator's own session, credentials and sidecar wire**: `orchestrator_adapter`.
- **What a remote server's commands do on a server, and how they are judged**: `remote_dirs`.

## Appendix

### Open questions

- **Tier `pod` — how is a conversation run on Kubernetes?** No deployment has asked for it (2026-12-26), so it is built
  when one does; until then the value stops the start (SBX-I1). Taken as the starting point: the agent's tools are those
  of tier `container`, and only what stands under the executor differs. Open until then: what makes and removes a
  conversation's pod and volume (SBX-I2), what keeps its network closed but for the listed destinations (SBX-I14), and
  how a command, an orchestrator's channel (SBX-C2) and files reach it.

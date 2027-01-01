# fzkken. Remote directories are attached through a remote-machine MCP server; the server asks the maker with a form elicitation — Decision Record

> ⚠️ **Partially superseded by ADR [yme5iy](yme5iy-what-a-conversation-attaches-is-a-remote-server-with-a-start-directory.md)** (2026-12-23) — §2 (2)'s tool names: they are `ReadRemoteServers` and
>   `EditRemoteServers`, and what is attached is called a remote server with a start directory. The rest stands.

> ⚠️ **Partially superseded by ADR [6am553](6am553-the-card-that-asks-for-a-remote-server-opens-the-apps-picker.md)** (2026-12-23) — §2 (5)'s card that names nothing of remote directories and §2 (6)'s
>   window as the only place with 둘러보기: a form may name the app's picker, and the card opens it. The rest stands.

> ⚠️ **Partially superseded by ADR [wpdbe7](wpdbe7-remote-servers-and-the-network-through-the-pc-leave-the-screen.md)** (2026-12-24) — §2 (6): the chat window is gone; a remote server is
>   attached and taken off through the MCP Server's card and the picker it opens. The rest stands.

> Date: 2026-12-22
> Decision: quring ships an MCP Server of its own, the remote directories server, registered in quring's registry like any
>   other. Its tools are a read of the conversation's remote directories and the servers its maker may attach, and one write
>   with `attach` and `detach`. The write asks the maker with an MCP form elicitation the server defines — the server (an enum of
>   the maker's candidates), the directory (the agent's suggestion prefilled) and the alias — and attaches on the chat window's
>   own core path only on the maker's confirm. quring draws any server's form on the conversation's confirmation card with one
>   generic renderer. The chat window stays beside it.
> Rejected: a native quring tool with a card of its own — a second way for a tool to reach the person, beside MCP, that only
>   this capability would use; a card shaped for remote directories — the form is the server's to define, and quring's card
>   must draw any server's form; asking in prose — the agent cannot attach, and the person's typed answer is not a choice
>   quring can check; removing the chat window — the maker could then attach only when the agent asks, and 둘러보기 cannot run
>   in a form; one tool per operation (`view`, `attach`, `detach`) — two write tools reach one window (UX-I5).
> 관계: partially supersedes [o4wn7s](o4wn7s-remote-directories-log-in-as-the-person-and-the-network-through-the-pc-is-one-switch-of-the-conversation.md)
>   §2 (6), [rd7pcn](rd7pcn-remote-directories-and-the-network-through-the-pc-replace-the-via-my-pc-switch.md) §2 (1) and
>   [brad93](brad93-remote-directories-are-a-general-function-of-quring-and-the-desktop-shell-only-their-sources-are-the-deployments.md)
>   §2 (1) and (4) — where the person alone chooses a conversation's remote directories, in its setup. Issue #11558.
> 영향 도메인: remote_dirs · quvi_app · ui_ux · console_chat

## 1. Context

quring has no setup sheet and no presets, so a conversation's remote directories are attached while it goes on (RD-I8). The
only door was a screen: the model chip's 원격 디렉토리 window. An agent that found it needed a server could only ask the
person in prose — "which server? please attach it" — and wait for a person who might not know the window existed. UX-I20 says
no operation is kept on a screen alone, and a write a person is responsible for is a card the person confirms. Lending one's
own account on a server to the agent is such a write.

The CTO's direction: when the agent judges it needs a remote directory it calls a tool; the tool asks the maker, human in the
loop, which server and which directory. Then: the question must be MCP's, defined by the server, not a card quring builds for
this one capability — the capability is a "remote machine" MCP server.

quring's MCP client already speaks the stateless revision, in which a server asks the person with `input_required` and a
form (`requestedSchema`). But the relay drew such a form only as Approve and Reject: a form that required any field beyond the
approval `choice` was refused as one quring could not put to the person.

## 2. Decision

1. **The remote directories server.** quring-agent serves it at `/mcp/remote`, with protected resource metadata that names
   quring as the authorization server and declares the `pc.call` scope. A deployment that uses remote directories registers it
   in quring's registry at the address it is reached at inside the deployment, as it registers quvi-data (AGH-I29): no server
   is attached by anything but the registry. Through the registry it reaches the self-run loop and, through the relay, Claude
   Code and Codex alike.
2. **Two tools.** `ReadRemoteDirs` reads what is attached, whether the maker's app is linked, the servers the maker may attach
   and 자주 쓴 곳. `EditRemoteDirs` takes `op: attach | detach`. Read and write are apart so wiring and gates treat the write
   alone; one write tool for one window, as UX-I5 counts tools.
3. **Who.** The server reads only the turn value quring gives a server that declares `pc.call`, for a turn of the
   conversation's maker who holds that scope's Permission (SHL-C13), checked against the server's own address. Without one —
   another participant's turn — it reads and changes nothing and says in words that the remote directories are the maker's.
4. **Attach asks with a form.** The form's `host` is a choice among the maker's usable candidates (RD-I8, RD-I29, RD-I30),
   each titled with its kind and tier; `dir` is prefilled with the agent's suggestion, else the maker's most used place on that
   host, else the host's default directory; `alias` with the agent's, else the host's name with `-2`, `-3`… The message says
   that commands need the desktop app, when it is not linked, and that 둘러보기 is in the chat window, when it is. On confirm the
   server attaches through the same core path as the window (alias rules, one directory per host, the host still usable), the
   participants' lists are marked, and the result tells the agent the alias, host, directory and kind. On decline it is told in
   words; detach is a confirmation of its own.
5. **The card draws any server's form.** When a server's form requires a field other than the approval `choice`, and every field
   is one string (free, or one of `enum`/`oneOf` values), number or boolean, the conversation's confirmation card draws the
   fields from the schema, prefilled with their defaults; Approve sends what the person filled, checked against the same schema
   on the server side of quring before the tool sees it. A field the card cannot draw keeps the old refusal. Nothing on the card
   names remote directories.
6. **The chat window stays,** on the same core path. The maker attaches there without spending a turn, and it is the only place
   with 둘러보기, which a form cannot run.

## 3. Why

- **MCP is the one door for a tool to a person.** quring already meets every server's questions through the relay's card; a
  native tool with its own card would be a second mechanism serving one capability, and the next capability would ask for a
  third. With the form the server's, the card stays generic, and an orchestrator that brings its own tools meets the same server
  the same way.
- **A server quring ships, not one the deployer writes.** ADR brad93 rejected remote directories as a registered server beside
  quring, because the deployer's service would carry the rules, the kept connections and the sandbox commands. This server
  carries none of that: it changes the conversation's list on quring's own core path. The commands stay the sandbox's `ssh` and
  `scp`, judged and queued as before.
- **The maker answers, as on the window.** The card is decided by the person whose turn raised it, and the server is told of a
  turn only when it is the maker's; a call is the maker's and runs as the maker's account, so another participant must not
  attach.
- **The window stays** because UX-I1 lets a write that has a card keep a screen beside it on one core path, and UX-I15 puts an
  operation on the conversation's own state on the conversation screen. Removing it would leave the maker no way to attach before
  the agent asks, and no 둘러보기 — the app's picker lists a customer's directories where an injected page cannot (RD-I13).
- **Rejected: one tool per operation.** Three names reach one window; UX-I5 counts each name as a cost the agent pays on every
  turn and finds two write tools on one screen the commonest wrong pick.

## 4. Consequences

- **`remote_dirs.md`** — RD-I8: the maker attaches on the chat window or on the card the remote directories server raises when
  the agent asks. RD-C1: the chat's routes and the server's write share the core path and the list marking. RD-C2: a command
  with nothing attached says the agent asks with the server's tool. New RD-C9: the server's tools, the form and the answers.
  Appendix: a row of the q-play differences.
- **`quvi_app.md`** — QAP-I7: a form that requires fields beyond `choice`, every field drawable, is asked on the conversation's
  card with its fields; an app's call keeps the refusal.
- **`ui_ux.md`** — UX-I1: attaching a remote directory joins the list of writes with a card and a screen on one core path.
- **`console_chat.md`** — CCH-I53 keeps the window; no change of rule.

## 5. Intended asymmetries / exceptions

- **The sandbox's commands stay commands, not tools of this server.** `ssh`, `scp` and `secret` keep their door, their token and
  their queue (RD-C2, RD-I33). Moving command execution behind the same server is not built; the recommendation is to keep it in
  the sandbox: a shell command composes with pipes, files and the agent's own scripts, the rules already judge it per call, and
  every orchestrator's shell reaches it without a tool round trip. Only a client with no shell would need it as a tool.
- **The server's tools need the `pc.call` Permission; the window does not.** The server learns the conversation only through
  the turn value, which quring gives a server only for a person holding its scope. A deployment grants it to the people who may
  lend their servers.
- **Form values pass in memory only.** As the card's secret fields do, the person's filled values reach the waiting call only on
  the instance that raised the card; a decision on another instance is refused and the card waits.

## Appendix

### Changelog
- **2026-12-22** — Written.

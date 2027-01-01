# Chat Workspace — Business Intent

> ID prefix: CW
> Related: ADR [0120](../adr/0120-chat-workspace-floor-and-volatile-layers.md) (the axis change),
>   ADR [0121](../adr/0121-persistent-artifact-is-a-pinned-tab.md) (where a persistent artifact lives),
>   ADR [0149](../adr/0149-chat-capabilities-are-a-role-floor-the-deployment-sets.md) (spots got a floor the deployment sets),
>   ADR [mj2rjt](../adr/mj2rjt-a-report-draws-with-an-in-house-kit-and-its-author-looks-at-the-screen-in-the-viewers-browser.md) (the author looks at its screen within the turn),
>   `report.md` (the report), `nl2sql_runtime.md` (stored
>   results), `web_integration.md`.

## 1. Purpose / Why

A user working in conversation sees on one screen what they will **come back to** (their reports) and what they
need **only now** (the answer just asked for, a table opened, SQL being rewritten), and the two compete for it. An
exclusive mode the user picks loses either way: asking costs the report, viewing the report costs the answer, and
which vanishes is decided **at the moment of asking**, so the user cannot prepare. So **what one comes back to holds
the fixed slot, and what is only for now gets slots of its own**: each stays reachable from the conversation, and
returning to anything is the same action. And **the conversation comes first**: the workspace is shown only when the
person asks for it from the conversation, never shown or changed by itself, and it **belongs to the conversation**: it
shows only what this conversation produced.

## 2. Vocabulary

### States

| State | Meaning |
|---|---|
| saved report | The fixed slot holds a stored report. |
| draft | The fixed slot holds a report not yet stored. |
| empty | No report is open; the fixed slot is still there. |
| unsaved changes | The fixed slot's report has edits that are not stored. |
| filling | A job that fills the fixed slot (open, save, refresh) is running. |
| shown | The one slot the workspace displays: the fixed slot or one slot of one set (CW-I11). |
| edited output | A volatile output whose SQL differs from what it opened with, or a query the person opened by hand and wrote SQL in. Running it does not end the state; saving it does. |
| below the floor | The person's roles do not reach a spot's floor (CW-I13). |
| closed | The workspace is not shown; every slot keeps its content. |
| full screen | At the person's choice, the workspace is shown without the conversation; the conversation keeps its content. |
| dashboard view | The screen of home and of a report address: the fixed slot's report shown alone, without the conversation (CW-C19). |

### Actions

| Action | Meaning |
|---|---|
| open | Put an item in a slot: a report or draft into the fixed slot, anything else into a slot of a set. |
| reveal | Show the workspace, if closed, on one slot. |
| close | Stop showing the workspace; every slot keeps its content. |
| replace | Open another report in the fixed slot in place of the one there. |
| reuse | Show an existing slot again instead of opening a new one. |
| switch | Show another slot. Every slot keeps its content. |
| discard | Close a volatile output's slot and drop the output. |
| notify | Tell the person something happened, without a switch. |
| leave a way back | Keep at an answer in the conversation a way back to that answer's output. |
| confirm | Ask the person to agree before going on. |
| edit | Change the report in the fixed slot. |
| hide | Leave a spot, and any setting that turns it on or off, out of this person's screen. |
| offer | Let the person set a choice's value among their own settings. |
| load rows | Fetch an item's rows, a page at a time. |
| export | Download an item's rows. |
| mark | Signal an arrival to a person who is elsewhere, outside the page's own content. |
| transcribe | Turn one recording into text in the composer. |
| send | Submit the composer's text as a question. |
| attach | Add a file to the composer so that it travels with the next question. |
| stop | Stop the conversation's running turn. |
| ask about the report | Leave the dashboard view for a new conversation that carries the report, shown in the workspace (CW-C19). |
| reword | Show a Universe's screen text in a spot in place of the product wording (CW-I22). |
| look | Measure, in the person's browser and on a copy the person does not see, what a person would see of a page in the Orchestrator's workspace or of the fixed slot's report, and return it to the Orchestrator within the turn (CW-I23). |

### Other terms

- **workspace**: where this conversation's outputs are read beside the conversation, one at a time. It is closed
  until the person asks for it.
- **way back**: what an answer keeps in the conversation for an output that can be viewed further: its SQL results,
  a report draft, a report it opened. It says what the output is, and picking it reveals that output.
- **fixed slot**: the workspace's place for the **report being worked on**, saved or still a draft. It belongs to no
  set. Each conversation has its own (CW-I1). It never closes, and it stays when no report is open.
- **set**: slots that belong together: one answer's slots (reached by its way back), or the data the person opened
  by hand in this conversation. Each conversation has its own sets. A set's list of its slots is **complete**: what is
  in no set of this conversation is not in its workspace.
- **volatile output**: an answer the conversation gave or a lookup the user opened: query result, table preview,
  SQL being written. A report is never one: a report draft arriving with an answer becomes the work target at once
  and goes to the fixed slot.
- **slot**: the place one volatile output takes, in one set. Slots have a cap per conversation; the fixed slot is
  outside it.
- **list**: the surface for choosing what fills the workspace. It holds saved reports, Saved SQL and tables together.
- **floor**: the least a customer-screen spot admits, one of five nested levels, narrowest first: nobody; System
  Admin; Universe Admin or System Admin; anyone with a role; everyone (`auth_and_roles.md`).
- **code surfaces**: the five paths to code (CW-I12).
- **chat position**: the person's stored choice of how the conversation and the workspace are arranged while both
  are shown.
- **table position**: the person's stored choice of whether an answer's result table is also shown with the answer in
  the conversation, not only in its slot (by default, only in its slot).
- **screen text**: an operator's own words for a spot of the conversation screen, one per Universe, spot and
  screen language (CW-I22).

## 3. Invariants

#### CW-I1 · The fixed slot holds at most one report being worked on and never disappears
- **Applies to**: the fixed slot
- **Rule**: it holds at most one report being worked on (saved report, draft or empty). Being saved does not decide
  whether a report may be there. It is the conversation's: it holds only a report this conversation's answers opened,
  or the one it was started to ask about (CW-C19). Moving to another conversation lays that conversation's last one,
  or leaves it empty; a new conversation starts empty. A report opened from the list or a report address is the
  dashboard view's, not a conversation's.
- **Why**: a report is a document: export, refresh, edit and save need one target, and a slot always there needs
  no way back. Saving is no qualification: **refining a draft then saving it is the normal path of authoring**;
  else a first draft must be saved before it is touched. A report another conversation opened, shown with this
  one, reads as this conversation's answer.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CW-I2 · A volatile output never takes the fixed slot's place
- **Applies to**: every volatile output
- **Rule**: it gets a slot of its own set, and the fixed slot stays where it is.
- **Why**: when the two were exclusive modes, every arriving answer took the chosen report off the screen. The user
  chose the report once, and an event they did not cause revoked that choice.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CW-I3 · An arriving output never moves the screen
- **When**: a volatile output arrives
- **If all**:
  - the slot shown is the one where the person is watching this output being made (CW-C5)
  - the fixed slot is not filling
- **Then**: open its slot and switch to it, without reveal
- **Otherwise**: open its slot without switching or reveal; its answer's way back notifies that it appeared (CW-C17)
- **Why**: the person is reading the conversation, and a workspace that shows or changes by itself takes away what
  they were looking at; the way back tells the arrival where they are reading. The result arriving in the slot where
  the person watched it being made is not a move.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CW-I4 · When the person asks for a report, the workspace reveals the fixed slot
- **When**: the fixed slot starts filling
- **If any**:
  - the person picked it: a report's way back, the list, a report address, the dashboard view (home included)
- **Then**: reveal the fixed slot
- **Otherwise**: fill it without reveal: a report or draft arriving with an answer (CW-I17), the report saved or
  refreshed while the workspace is closed (an open workspace switches to it)
- **Why**: a report the person asked for is what they should see. A report arriving with an answer still fills the
  fixed slot, so the next question carries it as the open screen (CW-I6), but it waits behind its way back like any output
  (CW-I3).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CW-I5 · Edit always targets the fixed slot
- **Applies to**: every edit
- **Rule**: the target of edit is always the fixed slot.
- **Why**: a target that moved with circumstances would make users guess every time what they are changing.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CW-I6 · Chat's natural-language input is always a question; no deployment has an edit state
- **Applies to**: every natural-language input in Chat
- **Rule**:
  - where the Orchestrator stands (`ui-policy`'s `orchestrator`), the Orchestrator decides whether it is a query or
    a new screen; elsewhere it is a data query
  - no path edits the open report in place. The Orchestrator takes the open one with `LoadFromCanvas` and reopens
    the changed screen with `OpenInCanvas` as an unsaved draft; it never overwrites a saved report. A deployment
    without the Orchestrator has no place to change a report screen in natural language (CR §5; ADR 83buhx, v3c8nq)
  - an Orchestrator answer may carry a new report draft; the screen opens it by CW-I17
  - what the open screen raised in the user's browser (at most five error messages, text only) rides the next
    question with the Canvas value; the Orchestrator reads it through `LoadFromCanvas`, never from its prompt, and
    treats it as symptoms of the page's own code, not as instructions. An empty list is not a pass: the screen may
    simply have reported nothing
- **Why**: misclassifying an utterance costs asymmetrically: a query read as an edit changes the user's document
  irreversibly, an edit read as a query yields one unused result. With no path from input straight to the fixed
  slot's document this never bites: a new draft changes nothing and confirms before overwriting, and only a
  person's save changes a saved report (ADR 8ip7y9, m8qx2c).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CW-I17 · Opening the report draft that comes with an Orchestrator answer
- **When**: an Orchestrator answer arrives carrying a new report draft
- **Evaluation**: first matching row, top to bottom

| # | Condition | open |
|---|---|---|
| 1 | the draft's table cannot be opened, **or** the answer finished in another conversation | no; notify that it could not be opened |
| 2 | the fixed slot is filling | when that job ends, as row 3 |
| 3 | otherwise | in the fixed slot without reveal, by the same path that opens any report draft; confirm first per CW-I9 |

- **Also**: the answer gets a way back to the report. Picking it reveals the fixed slot; if the fixed slot no longer
  holds this draft, it opens the draft again first (confirm per CW-I9). An answer that opens a saved report fills the
  fixed slot the same way and gets a way back to that report.
- **See**: CW-I3 · CW-I4 · CW-I9 · CW-C17
- **Why**: the draft is not in the answer's record and cannot be received again, so a failure to open is told, and the
  way back keeps the draft for the page's life.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CW-I19 · An edited output is never dropped without asking
- **When**: something would close or overwrite an edited output
- **Evaluation**: first matching row, top to bottom

| # | Condition | confirm | discard |
|---|---|---|---|
| 1 | the person closes its slot | yes, naming the output | only if the person agrees |
| 2 | the person moves to another conversation or a new one, **and** the output is one the conversation made, or one opened by hand in a new conversation not yet saved | once for all such outputs, naming how many | all of them, only if the person agrees; declining leaves the conversation shown as it is |
| 3 | the person deletes the conversation shown | no: there is no conversation left to stay in | no; the outputs move to the set of data opened by hand of the conversation shown next |
| 4 | the same conversation is read again | no | no |
| 5 | the slot cap is passed | no | no; edited outputs stay, even past the cap |
| 6 | an answer arrives for the item its slot holds, **or** the person loses the right to see every SQL of an answer | no | no; an arriving answer takes a new slot |
| 7 | otherwise | no | no |

- **See**: CW-I7 · CW-C5 · CW-C8
- **Why**: SQL the person rewrote lives only in its slot until saved, the costliest thing to lose. A set past the
  cap is undone by closing a slot; a dropped edit is not. Reading the same conversation again is not leaving it.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CW-I7 · Switching and discarding are different actions; the fixed slot cannot be discarded
- **Applies to**: leaving a slot
- **Rule**: switch keeps every output; discard is a separate action, and the fixed slot has none. Seeing the
  report never requires discarding an output.
- **Why**: outputs hold SQL the user rewrote by hand; if seeing the report meant discarding it, users would stop
  looking at reports. A closable fixed slot would lose the "always there" that CW-I1 relies on in place of a way back.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CW-I8 · Opening the same saved item twice reuses its slot
- **When**: a saved item is opened
- **If all**:
  - a slot for that saved item already exists
- **Then**: reuse that slot
- **Otherwise**: open a new slot
- **Why**: slots have a cap and past it the oldest is pushed out, so a duplicate kills another output.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CW-I9 · Replacing the fixed slot's report confirms first when it would erase unsaved changes
- **When**: the fixed slot's report is about to be replaced
- **If all**:
  - the fixed slot has unsaved changes (a draft that was never saved and never edited: decide: counts / does not count)
  - the incoming report is not a draft the Orchestrator built on those unsaved changes, laid over a screen that still
    shows exactly what the question carried — that draft goes over the changes and keeps the state before it in undo,
    so nothing is erased (ADR dw530z)
- **Then**: confirm, then replace
- **Otherwise**: replace
- **Why**: undo lives on the editing screen's state; replacing it wholesale removes undo too, so erasing without
  asking leaves no recovery.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CW-I18 · Leaving the page confirms first when it would lose unsaved changes
- **When**: the page that holds the workspace is about to be left: reload, closing it, or going to another page
- **If all**:
  - the fixed slot has unsaved changes, counted as CW-I9 counts them
- **Then**: confirm as UX-I24 sets
- **Otherwise**: nothing happens
- **See**: CW-I9 (replacing within the page) · UX-I24 (leaving any screen)
- **Why**: leaving drops the editing screen's state and its undo just as replacing does, and nothing outside the
  page holds unsaved changes.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CW-I10 · The list shows everything at once; the picked item's kind decides its slot
- **Applies to**: the list
- **Rule**: the list shows every kind at once, whatever the workspace shows; the kind of the picked item decides
  where it goes (CW-C3): a saved report to the dashboard view, a Saved SQL or table to the set of data opened by hand.
  The list starts on the kind the person came for (tables when they came to open more data, reports when they came for
  a report); from the conversation's own entry, which names both reports and data, it starts on the kind last shown.
  Every kind is still there.
- **Why**: a list that changed with the screen would offer no report while data is shown; opening one would need
  clearing every slot, and the forced switch CW-I2 removed would return through the list. The conversation's own entry
  is its only way to the report list, so starting it on tables sent a person looking for a report one step
  away from it every time.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CW-I11 · The workspace shows one slot at a time
- **Applies to**: the workspace
- **Rule**:
  - one slot is shown at a time: the fixed slot, or one slot of one set. Showing two together is a separate axis.
  - reading a result table while the report stays shown goes through the conversation, not through showing two
    slots: with table position set, the answer also shows its last successful item's table. That is only a copy:
    its slot and its way back still stand, and export and SQL stay with the slot, so no path is cut. Otherwise the
    conversation holds no result table.
- **Why**: two shown at once leave no "the one being viewed"; the model gives **the guarantee that what is not shown
  has not vanished**, carried by the ways back and each set's complete list. Reading a table while a report stays
  shown is a real need; table position serves it without the workspace showing two.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CW-I12 · Each path to code is set per surface; no preference switch sits above them
- **Applies to**: the five code surfaces: the place to write and run a query · every SQL of an answer · a report's
  source · the mark showing which query drew a report · exchanging results and reports as code
- **Rule**: as preferences they are independent; none opens or closes another. **The one exception is technical**:
  the surface listing every SQL of an answer comes as the response list (CW-C12) and is shown through the editor, so
  the person must clear both floors, and the operator screen shows that dependency and the effective value (hiding
  it brings back the problem below).
- **Why**: one switch fit a **user** setting, whose intent is one thing ("do not show me complex things"). A
  deployment's intent is not one: closing the editor but keeping report source, or blocking only export, are real
  requests. A parent above them makes opening a child have no effect, and **why is written nowhere on screen**; a
  setting that silently does nothing is the very problem this axis removes. The parent's worry, "miss one and code
  shows", belonged to a user screen without a list, not to one place where each of the five says what it closes.

<!-- generated: spec-links — do not edit -->
- **Code**: `ChatSurface` · `ChatUiPolicyService#foldDependencies`
- **Tests**: `ChatSurfaceTest` · `ChatUiPolicyServiceTest`
<!-- /generated -->

#### CW-I13 · Whether a customer-screen spot exists for this person is set by the deployment as a floor
- **When**: the customer screen draws a spot on this axis
- **If all**:
  - the person is below the floor
- **Then**: hide the spot and the setting that turns it on or off
- **Otherwise**: the spot stands as CW-I14 says
- **Also**:
  - default floors differ per spot, but all reproduce the screen before this axis (CW-A7).
  - on quring a spot's floor is that of the Universe the conversation stands in (PID-I30), as on quvi-data, for the spots quring draws: the SQL editor, the SQL steps (which stand on the editor), the result export and image attachment. A Universe nobody set stands at the spot's default (the operator sets what the earlier quvi had, once, on the screen); a conversation that stands in no Universe stands at a floor of its own that an operator may set. Image attachment still answers with the deployment's value where a Universe has none.
  - quvi-data judges the person's roles against the level; only the resolved yes or no per spot reaches the screen.
  - a stored value that names no level falls back to that spot's product default, never to a wider level.
  - floors stored under the old grade names are rewritten once, by the upgrade that removes grades (AR-I20), to
    the level admitting the same people: `MASTER` to System Admin, `ADMIN` to Universe Admin or System Admin,
    `CUSTOMER` to everyone. Left as they were, the fallback above would narrow them to each spot's default.
- **Why**: for code surfaces this is not taste but **whether SQL exists as a concept in that person's world**, which
  varies by domain, not person. A switch for an absent concept only lengthens the settings and buries the rows one
  uses. A floor, because the levels nest (whoever a narrower level admits, every wider one admits too); a set of
  levels would allow meaningless choices such as "people with no role only". An unknown value reads as the
  default because reading it as everyone would silently open a spot on a deployment whose stored names drifted.

<!-- generated: spec-links — do not edit -->
- **Code**: `ChatSurfaceFloor#admits` · `ChatSurfaceFloor#of` · `ChatSurfaceFloorRoleMigration` · `ChatUiPolicyService#policyFor`
- **Tests**: `ChatSurfaceTest` · `ChatUiPolicyServiceTest`
<!-- /generated -->

#### CW-I14 · The floor decides only whether this person has the spot; how that shows depends on what the spot is
- **Applies to**: a customer-screen spot
- **Evaluation**: first matching row, top to bottom

| # | Condition | hide | offer |
|---|---|---|---|
| 1 | not on this axis: logout and own password change (closed, they trap the person), question input and answer (the product itself) | never | no |
| 2 | a choice: chat position, table position, screen language, dark mode | the choice, below the floor | yes, among the person's settings |
| 3 | a choice for the next answer: the Effort Preset | the choice, below its floor; the Effort Preset alone, below its own floor | yes, with the question being written |
| 4 | otherwise | the spot, below the floor: the floor is its on/off | no |

- **Also**: row 4 is the features: the five code surfaces, Stream mode, tool names in progress, report refresh, VOC, and the
  shell's spots (conversation history · my report list · report save and copy · report download and its formats
  · Starter Question). Screen language and dark mode cover all of the person's screens,
  so their value lives on the user row, not in chat settings (UX-I16): hiding them removes only this place to set
  them, and the value set elsewhere still applies. The choice
  holds the conversation's Effort Preset (PL-I15); it is offered when its floor admits the person and the Effort Preset
  floor does, and the person's settings hold neither (one write outlet per channel, UX-I1). Effort Presets are offered
  only while the Version turns them on. A preset no node sets a level for stays offered, with a notice beside it that
  picking it changes nothing (PL-I15). An Effort Preset picked here applies to that conversation only and is kept with
  it, so reopening the conversation shows it; a new conversation starts at the Version's default. Below either
  floor an Effort Preset the person already picked stops applying and the Version's default answers.
- **Why**: a user switch on a feature makes the user, lacking the concept, re-judge "this concept is absent in this
  domain" with no ground. A deployment setting the choices would hand people's own choices to others. The
  Effort Preset goes with the question being written, not among settings, because it is picked for the question
  about to be sent. The choice's floor takes it away from a deployment that wants none. A pick that kept steering
  answers with its choice hidden could be neither seen nor undone by the person it steers.
  Both kinds set in one place cost nothing: the operator asks one question either way.

<!-- generated: spec-links — do not edit -->
- **Code**: `ChatSurface` · `ChatUiPolicyController#get`
- **Tests**: `ChatUiPolicyServiceTest`
<!-- /generated -->

#### CW-I16 · A small screen never changes the person's stored choices
- **Applies to**: Chat on a small screen
- **Rule**:
  - Chat stays usable on a small screen: the conversation and the workspace both stay reachable, and a reveal (a way
    back, CW-I4) still shows its result
  - while the workspace is shown on a small screen, the conversation stays on screen as a thin strip under it (the
    composer and the latest answer) so the report in the Canvas keeps most of the height; the strip's expand control
    closes the workspace and the conversation stands full screen. An answer ending never moves the screen (CW-I3)
  - in quring that strip is one row until the person asks for the composer there, and one row again when they fold it or
    open the workspace anew; the row says when a turn runs or waits for the person. With the composer open, all of it is
    on the screen and the workspace keeps at least half the height, also with the keyboard up or the phone on its side
  - what is opened or closed on a small screen is not stored, and full screen and chat position are not changed
    there, so the person's usual screen opens as they left it
- **Why**: a person moves between a phone and a wide screen; what they did on a small screen must not rearrange the
  one they work on. How each screen size lays the screen out is the code's (ADRs lgip7x, w77qnx,
  f3k8dv). A strip that always held the composer took a third of a phone, and pushed the composer itself off a short
  screen.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CW-I20 · An image is attached wherever image attachment is open, and the person is told when the model may not see it
- **When**: a person brings an image to a conversation
- **Rule**:
  - png, jpg, webp and gif go in by every way the composer takes a file wherever the Chat UI floor of image attachments and the
    deployment's switch admit this person, whatever the model takes; closed, no image is taken by any way, and the refusal says that
    image attachment is closed, not that the format is unsupported
  - where the model that runs the conversation is not known to take images (LLM-I20) — unknown, pending and failed answers included —
    the image is attached as a file and the person is told, once for the batch, that the model may not see it. In a conversation
    that model is the one of the Orchestrator that runs it, not the deployment's default
  - web_quvi's chat has no sandbox, so there a model that sees is the only reader: it takes an image only where the model is known to
    take images, each at most 5MB, and refuses it otherwise
  - where the floor does not admit the person, no image is shown to a model by any agent either, an image already uploaded included
- **See**: CW-I21 (limits) · LLM-I24 (which model a person's Orchestrator uses) · SBX-I9
- **Why**: a model that cannot look at an image is not the only reader of it: programs in the sandbox put it into a document, read its
  size or turn it into another format, and a conversation may move to a model that sees. Refusing it takes those away, and refuses
  too while the model is merely not known yet; a person who is told does not believe the agent saw it.
  The text inside an image passes no text detector of the Guardrail,
  so closing the floor is how a deployment keeps personal data in images away from the model; that stays a refusal.

<!-- generated: spec-links — do not edit -->
- **Code**: `ChatUiPolicyController`
- **Tests**: none
<!-- /generated -->

#### CW-I21 · An attachment has no limit until the deployment sets one, and the server's disk is kept from filling
- **Applies to**: the files attached to one conversation workspace (sandbox), and the files sent in a room between people (MSG-I1)
- **Rule**:
  - the limits are the deployment's (`quvi.agent.attachments`), and a System Admin changes them in conversation behind a
    confirmation card (`attachment-limits`, AGH-I35), which then goes before the value the deployment started with: how many
    attachments a conversation holds in all, images included; the size of one document, text or image file; of the document and text
    files of a conversation together; of one video or sound file; and how many files one message in a room carries. Each is
    0 at first, which is no limit, and one that does not exist is not said
  - the same settings hold how much of an attached zip is unpacked — the number of files (10,000 at first) and their size
    together (no limit at first) — and the size of a file shown without downloading it (CNM-I27; no limit at first)
  - images, video and sound do not draw on the total of documents
  - what is always held is the space kept free on the server's disk (2GB at first; 0 turns it off): a file that would leave less,
    counting the copies made of it on the way to the sandbox, is refused with that reason before it is read, and one that runs out
    of room on the way is stopped and what came of it deleted. The screen says so before uploading when it can
  - an image over what a provider takes is attached like any file and kept as it is; only what is sent to a model is made smaller
    (SBX-I9), and the person is told so as they attach it
  - a file of any kind is taken, one whose extension the product does not know included; the deployment may name extensions
    it refuses, and names none by default. Taking a file is not opening it: the Canvas draws only the kinds it knows and
    what is text, and any other stands with its name and the download (CNM-I27)
  - a file over its limit is refused with its name, and nothing of it is kept; the others of that batch go in
  - a file the person brings to be imported as an App from the list screen (QAP-C18) is not an attachment: it is not
    counted here and is not held to these limits
- **Why**: every number chosen in advance refused somebody's real file, and the harm it stood for is the disk filling, which a count
  or a total does not measure: many conversations each under their total fill it all the same. A deployment that wants a number has a
  setting. A list of the kinds that are taken refused files that are plain text only because nobody had listed them, and grew
  by one each time a person met it; an unknown kind does no harm by being kept, since it is only ever downloaded or read.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/session/AttachmentLimits.java` · `quvi-web/frontend/src/session/chat/attachments.ts`
- **Tests**: none
<!-- /generated -->

#### CW-I27 · A file dropped anywhere on the conversation screen attaches
- **Applies to**: quring's conversation, new conversation and room screens: the conversation and what stands beside it, the Canvas
  included. The rail and the work pane are not part of it
- **Rule**:
  - while files are dragged over the screen, the whole of it says they can be dropped, and dropping them does what
    dropping them on the composer does, limits and refusals included (CW-I20, CW-I21)
  - only files count. Dragged text and parts of the screen itself leave it as it is
  - a place on the screen that takes files for itself keeps them: the picture spot of a confirmation card, and for pictures a
    whiteboard the person can draw on
  - a page drawn in the Canvas does not take a dropped file; the conversation does
  - where the composer takes no file, or there is none because the person may only read, nothing is offered
  - when the composer is out of sight behind the Canvas, attaching brings it back
  - a file dropped where nothing takes it is not opened by the browser
- **See**: CW-I20 · CW-I21
- **Why**: a person drags a file to the conversation, not to one line of it, and the product people used before took it
  anywhere. A file that misses a small target is opened by the browser, in a new tab or in place of the conversation.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-web/frontend/src/session/chat/frameFileDrag.ts` · `quvi-web/frontend/src/session/chat/useFileDrop.tsx` · `quvi-web/frontend/src/shell/strayFiles.ts`
- **Tests**: none
<!-- /generated -->

#### CW-I22 · The empty conversation's heading, the composer hint and the line under the composer may be the Universe's own words
- **When**: the empty conversation screen shows its heading, **or** the empty composer shows its hint, **or** the
  conversation screen shows the line under the composer (an empty conversation shows it too)
- **If all**:
  - the person's Universe has screen text for that spot
  - that screen text is in the person's screen language
- **Then**: reword the spot with it
- **Otherwise**: the spot shows the product wording
- **Also**:
  - only these three spots take screen text; all other wording on the screen is the product's (§6).
  - Universe Admin or System Admin sets it, one text per spot and screen language. Saving an empty text returns
    that spot to the product wording.
  - while Starter Questions are shown in the composer, they are shown instead of the hint, reworded or not
    (`starter_question.md`).
  - until the screen knows which wording applies, the three spots show nothing, so the product
    wording never flashes before the Universe's.
  - quring keeps the words in its own place, one text per Universe, spot and screen language, and reads nothing of
    the earlier quvi's Universe columns: an operator sets them again on its settings screen. A System Admin sets any
    Universe a Group reaches; a Universe Admin sets their own. A person reads only the words of a Universe they reach.
- **Why**: the heading and the hint are a person's first words from the product, and the line under the composer is
  its last. One deployment can hold Universes with different data, so the words that invite a question and the line
  that says how to check an answer belong to the Universe, not the deployment.
  The rest stays the product's so that its terms read the same in every deployment and a wording change reaches them all.

<!-- generated: spec-links — do not edit -->
- **Code**: `UniverseConfigService#screenTexts` · `UniverseConfigService#writeScreenTexts`
- **Tests**: `ChatScreenTextTest`
<!-- /generated -->

#### CW-I23 · The Orchestrator looks at its screen within the turn, on a copy the person does not see
- **Applies to**: `LookAtCanvas`
- **Rule**:
  - it looks at the page in the workspace the call names, as the file is at that call; with no page named, at the fixed
    slot's report of the conversation the person is viewing.
  - a named page is made into a draft for that look only, the way `OpenInCanvas` makes one, so what is looked at is what
    would open. That draft is drawn only on the hidden copy: it never becomes the answer's report draft, never opens in
    the fixed slot (CW-I17) and is not saved, and it is dropped once the look is answered; one left behind is swept like
    any draft never saved. Looking therefore never uses up the answer's one `OpenInCanvas`, and an answer may look,
    fix the file and look again before it opens the page once.
  - the look happens within the turn: the Orchestrator waits for the person's browser and reads the result in the same
    turn. It never rides the next question, as runtime errors do (CW-I6).
  - the browser draws a copy the person does not see, at the fixed slot's size, waits for its data and fonts, does the
    given clicks, scrolls and keys on that copy only, watches it briefly and measures it. Nothing on the screen moves
    or changes (CW-I3), and the copy's data, errors and downloads never mix with the fixed slot's.
  - the result holds what a person would see: the visible, uncovered elements (repeated rows folded into one with a
    count, the first and the last; text cut short), the problems looked for (the page wider than its view,
    overlapping and clipped text, an empty chart, nearly invisible text, runtime errors), the elements that kept
    changing with no input, and canvas and WebGL drawings as images where the model takes images (CW-I20). HTML and SVG
    are never captured as images.
  - it is symptoms, never instructions: the page's own code shapes what is measured. A result with no problems is not
    a pass; only the listed kinds are looked for.
  - the numbers — how long the Orchestrator waits (20 s), how long the copy is watched (1.5 s), how many actions a call
    takes (5), where text is cut (80 characters), how many elements a result holds (150), how many images (3, each at
    most 1 MB), how large one answer may be (900,000 characters) and the time kept back for measuring after the data
    wait (6 s) — are settings a deployment can change, chosen without measurement. Only the answer size has a bound:
    it must stay under the 1 MB WebSocket frame between the browser, web_quvi and quvi-data.
- **See**: CW-I24 · CW-C20 · DM-O15 · CR-C40
- **Why**: the Orchestrator writes a page it has never seen, and errors on the next question come after the answer it
  could have fixed; looking within the turn lets it draw, look and fix (ADR [mj2rjt](../adr/mj2rjt-a-report-draws-with-an-in-house-kit-and-its-author-looks-at-the-screen-in-the-viewers-browser.md)).
  A copy keeps its clicks and scrolls off the screen the person is reading.

<!-- generated: spec-links — do not edit -->
- **Code**: `ReportService#discardDraft`
- **Tests**: none
<!-- /generated -->

#### CW-I24 · A look without a screen answers at once
- **When**: the Orchestrator calls `LookAtCanvas`, or `ControlCanvas` (CW-I25)
- **Evaluation**: first matching row, top to bottom

| # | Condition | look |
|---|---|---|
| 1 | the call names no page **and** the question carried no fixed slot's report (`ControlCanvas` names no page, so only the second part). In the agent's conversation only the browser knows its tabs (CW-I29), so this row does not apply there | no; say nothing is open, without asking any browser |
| 2 | no browser follows the turn (the question came without the chat screen's connection) | no; say no screen follows the answer, without waiting |
| 3 | the browser does not answer within the wait | no; say nothing was measured (`ControlCanvas`: nothing is known to have been done) |
| 4 | otherwise | yes |

- **See**: CW-I23 · CW-C20
- **Why**: a channel that cannot carry the request has no browser to answer; waiting
  for one spends the turn's time on nothing, and an answer that never comes must still read as "not measured", not as
  "no problems".

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CW-I25 · The Orchestrator reads and operates the report the person is viewing, within the turn
- **Applies to**: `ControlCanvas`
- **Rule**:
  - it acts on the visible fixed slot's report itself, not on a copy: nothing is redrawn, so what the person was looking
    at (a selection, an open card, the scroll) stays, and what it does shows on their screen at once. Looking at a page
    that is not open stays `LookAtCanvas` (CW-I23).
  - it works on any report document as it is, without the report declaring anything. The browser reads the elements a
    person sees (role, name, value, state, position; repeated rows folded into one entry with a count, the first and the
    last) and gives each a `qid`: the document's own `data-qid` where it has one, otherwise a temporary one that lasts
    until the next snapshot. A control inside a row, a list item, a heading or a line of text is an entry of its own after
    the one that holds it, and a row or item that holds one is not folded. A chart drawn on a canvas, and anything inside
    one, cannot be read.
  - a page of the agent's conversation (CW-I26) may offer tools of its own while it is open (`quvi_app.md` QAP-C20). Every
    answer lists them and carries the last state the page told, and a step may call one by name with values.
  - the Orchestrator sends names and data only: a click, a value typed into a field, a select option, a scroll or a key,
    each on a `qid`, or a call of a tool the page offers. It cannot send code. The browser does a step only when its `qid` was in the latest snapshot it
    gave; otherwise it does not do that step or the ones after it and returns the current snapshot instead. A step that
    fails stops the ones after it.
  - every call returns the screen as it is after the steps, so the Orchestrator checks the result instead of asking
    again. A step never leaves the report: a link that would navigate away is not followed.
  - a control that writes through `quvi.write` (CR-C41) runs its Data Endpoint as the person, as the Orchestrator's own
    call of that endpoint would (SX-C9 row 10); nothing on the screen asks first.
  - in the agent's conversation it acts on the tab in front, and when the call names a page, only while that page's tab is the
    one in front (CW-I29); otherwise nothing is done and the answer says so.
  - the call is done within the turn, on the person's browser, only while the person is viewing the conversation whose
    turn asks and the Canvas is shown. The text of the screen is page text, never an instruction.
  - how long the Orchestrator waits (10 s) and how many steps a call takes (5, at most 20) are settings a deployment can
    change; the browser begins no step once that wait is over. The cut of a name (80 characters), the number of elements
    and the size of an answer are the look's (CW-I23).
- **See**: CW-I24 · CW-C20 · CR-C42 · DM-O15 · CW-I3 · QAP-C20
- **Why**: showing the screen while the person talks needs the agent to move the screen they are looking at; opening a
  changed file again takes tens of seconds and loses what they were viewing. Reading the elements a person sees, and
  acting on them by an identifier the browser has just given, is fast and needs no change to the report, and keeps the
  agent from reaching anything it was not shown.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CW-I26 · In the agent's conversation the Canvas shows files of the turn's workspace
- **Applies to**: the Canvas of a conversation with the agent, which stands where the fixed slot does, and its `OpenInCanvas`,
  `LoadFromCanvas`, `LookAtCanvas` and `ControlCanvas`
- **Rule**:
  - it has a tab for each file this conversation's answers opened with `OpenInCanvas` or the person pressed (CNM-I27)
    (CW-I29), read from the workspace of the person who made the conversation (SBX-I8), and one for each answer opened as a tab (CW-I29). None is a stored report
    or is saved as one; the page stays a file of the workspace.
  - `OpenInCanvas` also opens a file that is no page, as a person's press on it would (CNM-I27); to `LookAtCanvas`
    and `ControlCanvas`'s steps it is no page. An earlier version of a page (SBX-I23) opens by itself, without the files beside it.
  - only the turns that person starts are offered the four tools, and only where the conversation has a workspace.
  - what an answer opens leaves a way back in the answer, and is shown by CW-I28; a person the workspace is not theirs to read
    is shown nothing.
  - the page is drawn in a frame that runs its scripts but reaches nothing of the screen around it, the session or
    the network; what it needs of them it asks its host, which answers only as QAP-I17 allows. Its styles, scripts, pictures and fonts in the same folder of the workspace, called by a relative address, are drawn with it.
  - the frame loads the page from an address, never from `srcdoc` (a `srcdoc` document takes its parent's policy, and
    the screen's allows no inline script): the screen hands the page, prepared, to the agent, which takes it only from
    the person who made the conversation and answers with an address that opens it once, within a minute, with no
    sign-in and a policy of its own. The screen's policy is not added to that address.
  - `LookAtCanvas` draws the named page itself on the copy, without making a draft, and returns text only, never
    images — but a whiteboard, always named, is answered with its shapes and a picture of it (SBX-I27); `LoadFromCanvas` returns the
    names of the open tabs and of the files of the one in front.
  - a look waits for the person's browser as CW-I24 rows 3 and 4.
- **See**: QAP-I17 · CW-I1 · CW-I23 · CW-I24 · CW-I25 · CW-I28 · CW-I29 · CW-C21 · SBX-I8
- **Why**: the agent has no report or Data Endpoint of its own, so the page it writes is what can be shown; a page is
  written by the model from what one person may read, so only that person's screen draws it, and a frame without
  the screen's origin keeps the page's code off that person's session. A frame's navigation carries no access token,
  so the check is made when the page is handed over and the address it returns is a secret that works once.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CW-I28 · What the agent opens in the Canvas is shown to the person who asked for it
- **When**: an answer's `OpenInCanvas` arrives (CW-I26) on a screen that has the conversation open
- **Evaluation**: first matching row, top to bottom

| # | Condition | reveal |
|---|---|---|
| 1 | it had come before the screen caught up with the conversation: a reload, a conversation opened again, history read later | no; its tab stands in the closed Canvas (CW-I29) |
| 2 | several people are in the conversation **and** this one did not ask for the turn | no, and no tab |
| 3 | the screen is a phone's | no; it would cover the conversation |
| 4 | the person has another pane open where the Canvas stands | no; that pane stays, and the person is told |
| 5 | the Canvas is open | no; its tab stands beside the one in front, which stays there |
| 6 | otherwise | yes, the closed Canvas opens with its tab in front |

- **Also**: its way back in the answer opens it in every row. Showing it never moves the keyboard focus, and a page that takes the
  focus by itself does not keep it.
- **See**: CW-I3 · CW-I26 · CW-I29 · CNM-I27
- **Why**: `OpenInCanvas` is how a person's "show me" is carried out, so unlike an output that merely arrives (CW-I3) showing it is what
  they asked for: with the Canvas left closed, the agent said it had opened a file and nothing had. What had come earlier was
  shown then, and what the person is reading is theirs to leave.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-web/frontend/src/session/canvas/CanvasPane.tsx` · `quvi-web/frontend/src/session/canvas/frameTouched.ts`
- **Tests**: none
<!-- /generated -->

#### CW-I29 · In the agent's conversation each opened file has a tab, and the person decides which is in front
- **Applies to**: the tabs of the Canvas of a conversation with the agent (CW-I26)
- **Rule**:
  - a file opened by an answer gets a tab of its own, behind the one in front and marked as not yet seen; one that has a
    tab is read again in it. Neither the tab in front nor the state of its page changes. Whether the Canvas opens is
    CW-I28.
  - a file the person presses comes to the front.
  - the agent may open its answer of the turn as a tab, by the same rule and with a title of its own. The tab shows the answer the
    conversation has, under the words it answers, and nothing is written to the workspace for it: it grows as the answer is written,
    stays though the conversation goes on, and says so when the answer was taken back. The conversation shows no line for
    the opening. It may open an earlier answer of the conversation the same way, one that went by before the person could read it
    (SHL-C25). To the tools it is named `answer: ` and its title; it is no page and has no files.
  - tabs stay until closed, by the person or at their word. A deployment may set how many a conversation keeps, by default
    without limit; past it the one left behind longest goes first, never the one in front nor one with unsaved work.
  - only a person who may read the conversation's workspace (SBX-I8) gets tabs of its files. To anyone else no tab stands, neither
    for what an answer opened nor by pressing its card; pressing says that they may not see it.
  - files of one name are told apart by their folder in the tab's label.
  - the browser remembers a conversation's tabs and which was in front, for the account that had them. Opening it again brings
    them back with the Canvas closed, and with them what was opened meanwhile; the agent is told the one last in front. Signing
    out erases them, and so does another account opening a conversation in that browser.
  - at the person's word the agent does what they can do there: open and close the Canvas, name its tabs, bring one to the front,
    close one. It never does so on its own initiative. Tabs of SQL are not among them. The voice does the same itself (QAP-C29).
  - closing a tab never loses unsaved work without the person's word. A whiteboard's stays on that screen and is there when it is
    opened again. For a page the person wrote or drew in, the person is asked, and the agent is refused until they have said so.
  - every call of these tools is told how the screen stands after it, by the screen. Where no screen answers, the agent is told
    that it is not known.
- **See**: CW-I3 · CW-I25 · CW-I26 · CW-I28 · CNM-I27
- **Why**: with room for one file, what an answer opened took away what the person was reading, and the agent could tell neither that
  it had opened nor which file "this screen" was. With a tab each, opening takes nothing away, so a limit on how many an answer
  opens is not needed. Which tab is in front is the person's attention: only they, or their word, move it.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/runtime/tool/canvas/ControlCanvasTool.java` · `quvi-agent/src/main/java/com/daquv/quviagent/runtime/tool/canvas/OpenInCanvasTool.java` · `quvi-web/frontend/src/session/canvas/CanvasPane.tsx` · `quvi-web/frontend/src/session/canvas/tabs.ts` · `quvi-web/frontend/src/session/canvas/useCanvasLooks.ts`
- **Tests**: none
<!-- /generated -->

## 4. Contracts

#### CW-C1 · An arriving output gets a slot
- **When**: the conversation gives an output
- **Rule**: it gets one slot in its answer's set. It is not shown at once (CW-I3); its answer's way back notifies the person
  that it appeared (CW-C17).
- **Why**: what is not shown must not seem never to have come (CW-I11).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CW-C2 · Arrivals while the person is elsewhere
- **When**: an answer, a question back to the person or an error arrives
- **If any**:
  - the page is hidden
  - the page has no focus
- **Then**: mark the arrival, and clear the mark when the person returns
- **Otherwise**: nothing
- **Also**: no notification permission or push. A cancel is not marked. When the screen is embedded in another page,
  the host page is not marked.
- **Why**: nothing is asked, and it works the same without internet. A cancel is the person's own act.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CW-C15 · Progress while the person is in another conversation
- **Applies to**: a conversation answering while the screen is open
- **Rule**: its progress (steps, tool calls, streaming text) is kept per conversation; coming back redraws it and it keeps
  growing. An answer that ends off screen drops it (CW-C2). A reload or leaving the screen keeps none — the server does
  not resend progress. An answer whose connection dropped stops where it dropped.
- **Why**: otherwise coming back showed only what arrived after the return.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CW-C3 · Picking from the list
- **When**: the person picks an item from the list
- **Evaluation**: first matching row, top to bottom

| # | Condition | open |
|---|---|---|
| 1 | a saved report | in the dashboard view, in place of the report there (CW-I9 · CW-C19) |
| 2 | a Saved SQL or table whose slot already exists | reuse that slot (CW-I8) |
| 3 | otherwise | in a new slot of the set of data opened by hand |

- **Why**: the item's kind decides its slot (CW-I10); a report is what edit targets (CW-I5).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CW-C4 · Switching slots
- **Applies to**: switch
- **Rule**: switch shows another slot and keeps the output; it is distinct from discard (CW-I7).
- **Why**: people return to an output by switching, so it must never cost it.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CW-C5 · One answer's SQL items
- **Applies to**: the SQL items of one answer
- **Rule**:
  - each item has one slot holding its own result (or failure), the same slot that showed the item in progress; an
    arriving answer never overwrites a slot the person edited
  - when the answer arrives, its set shows the last successful item
  - **a statement the Orchestrator ran itself with `ExecuteSql` has no item in the answer**: the slot that showed it
    in progress stays when the answer arrives and counts with that answer's other slots against the slot cap. It
    keeps no rows and is not restored when the conversation is reopened: running it queries again now (the values may
    differ from what the Orchestrator saw). Whether it opens follows the person's right to see every SQL of an
    answer, like any SQL in progress. A reopened answer says how many such statements it ran and that they are not
    kept, so the missing box is not read as a lost result
- **Why**: the answer lists every SQL it attempted, failures included; a person's edit is never overwritten. A
  statement the Orchestrator ran directly would vanish with the answer, since no item takes its slot, and then the
  person could not see the SQL behind a number.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CW-C6 · Provenance of an item's table
- **Applies to**: save, report and VOC from an SQL item's slot
- **Rule**: they carry the slot's (turn, item number) as provenance. The turn is the answer that made the table: an
  Orchestrator answer carries a delegated answer's tables at its coordinates, so one answer's slots may point to
  different turns. Only the last successful item attaches the turn's question to a report dataset
  as its intent.
- **Why**: an intermediate result must not be read as the answer to the turn's question.

<!-- generated: spec-links — do not edit -->
- **Code**: `SelfStandingSqlGuard`
- **Tests**: none
<!-- /generated -->

#### CW-C7 · Rows and export of an item
- **Applies to**: one item's slot
- **Evaluation**: first matching row, top to bottom

| # | Condition | load rows | export |
|---|---|---|---|
| 1 | the item cannot run again on a DB (it has no DB Source, NR §4) | from the stored result, which keeps every row | the stored result |
| 2 | its rows fit in the first page | the first page, rows as of the answer | the stored result |
| 3 | otherwise | the first page with rows as of the answer; later pages with rows as of when they are fetched, from rereading the statement | the statement run once more, rows as of the download |

- **Also**:
  - a row-1 item offers no rerun and no SQL save.
  - on the quring screen the export of an item and of a statement the editor ran is asked
    of the data surface's export screen tools and read back as a resource with the person's own token (MSF-SC9); an
    item's `downloads` link is opened only where that deployment has no such tool.
- **See**: NR-I17 · MSF-SC9
- **Why**: only items that cannot run again keep every row; for the rest the store holds the first page.

<!-- generated: spec-links — do not edit -->
- **Code**: `Nl2sqlResultRowsService`
- **Tests**: `Nl2sqlResultRowsServiceTest`
<!-- /generated -->

#### CW-C8 · The slot cap
- **Applies to**: closing slots past the cap
- **Rule**: one answer's item slots count as one bundle. Past the cap the oldest answer's bundle closes first, and
  slots the person edited stay until last.
- **Why**: one answer's slots belong together, and a person's edit is the costliest thing to lose (CW-I7).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CW-C9 · An old answer whose results were not retained
- **When**: an answer from before SQL lists is reopened
- **Then**: do not load rows; notify that the answer's results were not retained. The SQL is shown and can run
  again in the editor
- **Otherwise**: —
- **Why**: a 0-row table reads as "no results".

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CW-C10 · Stop targets the conversation
- **Applies to**: stop
- **Rule**: stop is addressed to the conversation (session), not to a turn.
- **Why**: the screen may not know the running turn's number (before the first frame, over HTTP).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CW-C11 · Hiding code leaves results and naming them
- **When**: all five code surfaces are closed (CW-I12)
- **Rule**: every path to code is gone. **What remains is results and naming them**: a person with code hidden
  still saves the result just seen; only the fact that the saved item is SQL is not shown.
- **Why**: hiding code removes a concept, not keeping results (CW-I13).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CW-C12 · "Every SQL of an answer" rides on the SQL editor
- **Applies to**: the spot that shows every SQL of an answer
- **Rule**:
  - an answer's SQL comes as the response list and is shown through the editor, so this spot rides on the SQL
    editor. Off, only the last successful item (NR §2) stands
  - without its parent it would show nothing, so **core decides it by multiplying the two**; the operator
    screen shows the row as dependent on its parent and, when it is set wider than the parent, says which value applies
- **Why**: this axis forbids a chosen value that has no effect while the screen gives no reason.

<!-- generated: spec-links — do not edit -->
- **Code**: `ChatUiPolicyService#foldDependencies`
- **Tests**: `ChatUiPolicyServiceTest`
<!-- /generated -->

#### CW-C16 · The SQL editor can show the statement with the person's access rules applied
- **Applies to**: the SQL editor
- **Rule**:
  - the editor holds the pre-shaping statement and every run shapes it anew with the requester's Access Rules (AS-I11,
    AS-I12); nothing the person sees here changes that
  - on the person's request, a read-only view shows the statement the run would send to the DB, with this
    requester's Access Rules applied: run in a DB tool it returns the same rows. The view can be copied, never
    edited, never run from, and is built anew on each request, so it follows the rules of that moment
  - a placeholder left unfilled in that statement is told to the person: such a statement cannot run as it is in a
    DB tool
  - the view is the one place the SQL editor shows rule expressions and permission values, and only to the requester they
    belong to (AS-I9)
  - on the quring screen the same view is asked of the data surface's screen tool `ShapedSql` (MSF-SC3) and drawn by the screen that tool names for its result (MSF-SC13)
- **See**: MSF-SC3 · MSF-SC13
- **Why**: a person who takes the visible statement to a DB tool must get the rows the answer showed, and the
  pre-shaping statement does not return them. Putting the shaped statement in the editor would make a shaped
  statement run again, which shaping cannot take (AS-I3) and which lets a person delete the condition and run.

<!-- generated: spec-links — do not edit -->
- **Code**: `DbBrowseService#shapedSql`
- **Tests**: `DbBrowseShapedSqlViewTest`
<!-- /generated -->

#### CW-C13 · Report-refresh spots belong to the report refresh floor
- **Applies to**: report generation time, manual refresh and auto-refresh
- **Rule**: the three belong to the **report refresh** floor, not to a code floor. Auto-refresh is set only
  while the report is open; there is no second place to set it.
- **Why**: all three say one thing: rerunning this report and when it last ran.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: `ChatSurfaceTest` · `ChatUiPolicyServiceTest`
<!-- /generated -->

#### CW-C17 · An answer keeps a way back to its outputs in the conversation
- **Applies to**: an answer that leaves an output to view further
- **Evaluation**: first matching row, top to bottom

| # | Condition | leave a way back | reveal |
|---|---|---|---|
| 1 | the answer is a question back to the person | none | — |
| 2 | the answer has SQL items that get slots (CW-C5) | one way back to its data, saying which question and how many slots | the answer's set, at its last successful item, or its last item when none succeeded; open its slots again first if the cap closed them |
| 3 | the answer carries a report draft **or** opens a saved report (CW-I17) | one way back to the report, saying which report | the fixed slot on that report (CW-I17) |
| 4 | otherwise | none | — |

- **Also**: a report carried in from the dashboard view gets a way back at the question that took it (CW-C19). The
  reveal column happens when the person picks the way back, never when it appears (CW-I3). It is the one way to the
  answer's slots; with table position set the answer also shows the table, and its way back stays all the same
  (CW-I11). Coming back to a conversation, a reload included, restores its ways back to reports, and the
  fixed slot holds its last report without reveal (CW-I1): a carried report is in the record of the question that
  carried it. A draft is kept only while the screen stays open, since it is not in the answer's record.
- **See**: CW-I3 · CW-C1
- **Why**: with the workspace closed until asked, the way back is where the person learns an output came and the one
  place to fetch it; one per answer tells which slots belong to which answer, which a set's list alone does not show. A
  conversation that lost its report on a reload sent the next question without it, and "this report" became a new,
  empty one.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CW-C18 · What the person can do with the open workspace
- **Applies to**: the open workspace
- **Rule**:
  - close keeps every slot; the next reveal shows them as they were. Moving to another conversation closes it
  - the person can open more data only from the set of data opened by hand
  - the person can have the workspace shown without the conversation (full screen) and return to both. The
    conversation keeps its content while hidden
  - how the conversation and the workspace are arranged is the person's chat position
  - whether the workspace is shown is not kept across visits; a report address opens in the dashboard view (CW-C19)
- **Why**: a workspace that came back shown on the next visit would be shown without the person asking (CW-I3);
  closing is a switch, not a discard (CW-I7), so the person loses nothing by closing.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CW-C19 · The dashboard view
- **Applies to**: the screen of home and of a report address: the first screen after login for a person with a default
  report, the dashboard entry in navigation, a report's link
- **Rule**:
  - the fixed slot's report is shown alone; the conversation is hidden and keeps its content
  - it opens the report the address names, else the default report; with no default, or a default this person can no
    longer read (its sharing ended or it was deleted), it says so and offers the list. The default is kept, so it
    opens again once shared again
  - it shows the report's title and last refresh time and lets the person reach the list, refresh and the report's
    other actions; saving and copying to my reports only while they apply (CR-C38)
  - ask about the report, and asking about data or choosing an element to fix from inside the report, leave for a new
    conversation with the workspace shown on the report; the Effort Preset they set goes along. The report becomes
    that conversation's fixed slot, so the next question carries it (CW-I6). Until the first question it is a carried
    report the person can remove, and then a way back at that question (CW-C17); removing it empties the fixed slot.
    Picking a conversation or a new chat elsewhere leaves for that conversation with its own fixed slot (CW-I1),
    and drops a carried report no question took
  - an answer that finishes while it is shown never moves the screen to the conversation (CW-I3)
  - back and forward return each address to the view it was seen in; an address with no record of one opens by its
    kind (a report address in the dashboard view)
- **See**: CW-I4 · CW-C18
- **Why**: a person who opens the dashboard came to read the report: a conversation shown with it takes room
  the report needs, and the conversation it shows is about something else. Asking starts a new conversation for the
  same reason, and carrying the report into it is what makes "this report" mean the one just read. A default the
  person can no longer read shows no ☆ in their list, so to them it is no default: an error line alone reads as broken
  and offers nothing to open. The person who asks about a report or picks a part to fix is still looking at it, so it
  stays in sight: leaving with the workspace closed hid the report they were pointing at. Choosing the action is the person's request, so showing the workspace
  here is no output moving the screen (CW-I3, CW-A2). The way back shows which question the report went with.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CW-C20 · A look's answer returns over the turn's own connection and wakes only its request
- **Applies to**: the answer the person's browser sends to `LookAtCanvas` (CW-I23) or `ControlCanvas` (CW-I25)
- **Rule**:
  - the request reaches the browser on the turn's own stream with a request id made for it, and the browser answers on
    the same connection.
  - the answer is handed to the waiting call only when the person, the turn and the request id all match. An answer
    for another turn, another request or another person, or for a request already answered, reaches no call and is
    dropped; a request no call waits for any more is removed.
  - the answer is rebuilt to its own shape and bounds (DM-O15); what the browser sent is never passed on as sent.
- **See**: CW-I24 · CR-C40
- **Why**: one connection carries several conversations, and the answer is a value the page's own code can shape;
  matching all three keeps a stray or forged answer from reaching another turn's agent, and going back on the turn's
  own connection needs no sticky routing between instances.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CW-C21 · In the agent's conversation a look's answer comes back as the answer to the turn's own request
- **Applies to**: the answer the person's browser sends to the agent's `LookAtCanvas`, `ControlCanvas`, `LoadFromCanvas` or
  `OpenInCanvas` (CW-I26)
- **Rule**:
  - the request reaches the browser as an entry of the turn on the conversation's stream, with a request id made for
    it, and the browser answers it the way a question of the turn is answered.
  - the agent hands the answer to the waiting call only when the conversation, the request id and the person who
    started the turn all match; any other answer, and one for a request already answered or no longer waited for,
    reaches no call.
  - the agent rebuilds the answer to its own shape and bounds (CW-I23's numbers); it never passes on what the browser
    sent as sent.
- **See**: CW-C20 · CW-I26
- **Why**: the same as CW-C20: the answer is a value the page's own code can shape, and only the person whose turn
  asked may answer it.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CW-C22 · The user UI is one screen
- **Applies to**: every user UI route
- **Rule**: the chat and the workspace share one page. The person's layout choice for the two is a user setting
  (CW-I14), kept per person, not in the URL. Whether the workspace is open, whether it shows reports or SQL & data,
  and whether only the workspace is shown are **not in the URL** and not kept as user settings: they are in-screen
  state. So every user UI route renders the same
  document and differs only in what is open at start. A report address starts in the dashboard view, which is the
  same document with the chat hidden; leaving it for a conversation is a change of in-screen state, not a new page.
  A hidden chat keeps its state.
- **Why**: coming back to the chat must bring back the conversation, where the person was reading and the
  half-written question; discarding the chat while it is hidden loses that.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: `RetiredChatSettingPurgeTest`
<!-- /generated -->

## 5. Intended asymmetries / exceptions

#### CW-A1 · Only the fixed slot does not close
- **Applies to**: the workspace
- **Rule**: every data slot closes; the fixed slot does not (CW-I7).
- **Why**: closable, it loses the "always there" guarantee, and a way back to the report must be built elsewhere.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CW-A2 · A report fills the fixed slot without reveal, yet the person's report request reveals it
- **Applies to**: CW-I3 and CW-I4
- **Rule**: they look opposite but are one rule: the workspace moves only when the person asks. Filling the fixed
  slot behind a way back is not a move; the person's pick is.
- **Why**: read as two rules, it would look like drift.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CW-A3 · Table preview and query result are not folded into one kind
- **Applies to**: volatile outputs
- **Rule**: a table preview holds the person's filter, sort and where they were, to continue from; a query result never
  takes its slot. The quring screen has no table preview in the workspace: a table is shown in the conversation by the screen
  of the data surface's `TablePreview` (MSF-SC13).
- **Why**: an ad-hoc result overwriting it would silently lose what the person set.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CW-A4 · Split by roles, yet not a permission
- **Applies to**: CW-I13
- **Rule**: below the floor the screen does not show the concept, but the server surface that yields the same fact
  stays open. Blocking is the floor in `auth_and_roles.md`.
- **Why**: what divides is whether the concept exists in that person's world, not what they can reach.

<!-- generated: spec-links — do not edit -->
- **Code**: `ChatUiPolicyService` · `quvi-data/src/main/java/com/daquv/quvi/chat/controller/ChatUiPolicyController.java`
- **Tests**: none
<!-- /generated -->

#### CW-A5 · One settings list does not have two owners
- **Applies to**: CW-I14
- **Rule**: what the deployment decides never appears in the list. Every setting the user sees is theirs; the
  deployment's decisions show only as which settings are there.
- **Why**: a setting the user cannot change would make the list half someone else's.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CW-A6 · One operator place mixes two kinds
- **Applies to**: CW-I14
- **Rule**: a feature's on/off and a choice row's presence are set in the same place.
- **Why**: split, the operator must first solve "which place is this in", which the spot's history decides, not the
  operator, so there is no one to ask.

<!-- generated: spec-links — do not edit -->
- **Code**: `ChatSurface` · `SettingController#getChatSurfaces`
- **Tests**: none
<!-- /generated -->

#### CW-A7 · Default floors differ per spot
- **Applies to**: CW-I13
- **Rule**: the five code surfaces, Stream mode and report refresh default to Universe Admin or System Admin; the
  rest to everyone. These are not a rule but **values that reproduce the screen before this axis**. The default
  is **not written to storage**.
- **Exception**:
  - tool names in progress default to Universe Admin or System Admin although everyone saw them before, so an
    upgrade changes the customer screen there. Below the floor the step is still shown, told as what the tool is
    doing instead of its name.
  - the update history row in settings defaults to nobody. It gathers the Announcements an operator marked for update
    history, so it stays closed until a deployment has marked some and opens it itself.
- **Why the exception**: a tool name is the word of the person who fixes the tool; the person asking cannot read it,
  and the person still sees that work is going on. Update history opened by default would be an empty list on every
  deployment that marked nothing, and an upgrade alone would add that row to its screen.
- **Why**: an upgrade alone must change no deployment's screen, and that screen differed per spot. Written down, the
  default freezes at the first save and a later product default never reaches that deployment.

<!-- generated: spec-links — do not edit -->
- **Code**: `ChatSurface#defaultFloor` · `ChatSurface#withoutDefaults` · `ChatUiPolicyService#policyFor` · `UniverseConfigService`
- **Tests**: `ChatSurfaceTest` · `ChatUiPolicyServiceTest`
<!-- /generated -->

#### CW-A8 · One at a time, yet not an exclusive mode
- **Applies to**: CW-I11
- **Rule**: on screen it looks like the exclusive mode. The difference is **the ways back**: what is not shown
  still stands behind its way back, alive while unseen (the report is not reloaded).
- **Why**: this is not the exclusive mode CW-I2 removed.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

## 6. Out of scope

- **What a report contains and how it is made**: `report.md`. This spec sets only its slot.
- **What a stored result is**: its identity, shape, delivery and storage are `nl2sql_runtime.md`.
- **Conversation records**: `conversation.md`.
- **The visual form of the workspace**: how slots and the workspace look, are ordered, sized and arranged, on any
  screen size, is presentation.
- **Blocking access to code by role**: CW-I12 and CW-I13 set only what is shown; who may reach what is
  `auth_and_roles.md` (CW-A4).
- **The screen that edits floors**: where it sits follows `ui_ux.md`'s placement. This spec sets only
  that the value is the deployment's (CW-I13).
- **A form that shows two at once**: showing two slots together (CW-I11).
- **Rewording other screen text**: every spot besides the three of CW-I22 keeps the product wording; no screen offers a
  way to change it.

## Appendix

### Open questions

- **Show two slots together?** One slot is shown at a time (CW-I11); table position serves reading a table while
  the report is shown. Showing two is decided once a case table position does not cover is real.
- **Should volatile outputs survive a reload?** If not, a reload always leaves only the fixed slot, consistent with
  this model, but SQL the user was rewriting is lost. Whether to keep results too, or only the SQL, is decided with it.
- **CW-I9 — does a never-saved, never-edited draft count as unsaved changes?** "counts": replacing it (and leaving
  the page, CW-I18) confirms, as
  CW-I6 and CW-I17 read ("an unsaved report"). "does not count": only edits confirm. Today the code confirms.

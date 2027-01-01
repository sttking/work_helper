# Conversation, session and history data model — Business Intent

> ID prefix: CNM
> Related: `console_chat` (CCH) · `quvi_link` (QLK) · `mcp_server` (MSV)

## 1. Purpose / Why

Every user interaction in quring is a sequence of short utterances on the chat screen (`console_chat`), flowing down two branches — the conversation orchestrator, the only destination of plain text (a per-session sandbox, ADR qp0028 · ADR qp0048) on a THREAD session, and the PR coding agent. Both must work *on top of past turns*: a conversation must "ask on from yesterday's analysis", a PR plan must know the previous plan in the same workspace, and an operator must be able to reconstruct who asked what, when. Without it every utterance is a context-free one-off, the narrative breaks at each claude session reset, and blocks and failures vanish untraced.

This domain owns that *persistence backbone* — the session, the turn, the summary, the CLAUDE.md snapshot, the user's persistent state and the chat principal mapping. The conversation, PR and the admin history viewer all sit on it. The core tension: *two modes (read-only and PR) mix into one chat channel* — when their turns piled into one session, a PR plan leaked into read-only answer context (the 2026 "더 쉽게 설명해봐" case, commit 354263f). So the model's first duty is to *separate the two modes at the persistence level by session kind and turn stamp*; on top it layers dedup, content-addressing, system action tracking and the anchor routing key.

## 2. Vocabulary

### States

| State | Meaning |
|---|---|
| THREAD | A session kind: a thread's own conversation — 이전 대화 included, under the key `main`. |
| PR | A session kind: 1:1 with one workspace. |
| READ_ONLY | A session kind: a value only sessions that ended before q-play#808 carry — kept as history for `/resume`; the open ones became THREAD `main`. Its target may be empty (CNM-I1a). |

### Actions

| Action | Meaning |
|---|---|
| record | Store a question (or system action, or anchor) as a turn with no answer time (CNM-C2, CNM-C4, CNM-C5). |
| fill | Write the answer text, tool history and answer time into the open turns (CNM-C3). |
| restore | Put a fresh claude session's prior non-system turns before the query (CNM-C8). |
| /clear | End the active session of the place it is sent from and open a new one (CNM-I2). |
| /resume | Open a new session continuing an earlier one, linked as its parent (CNM-I2). |
| /compact | Absorb turns into a Summary, marking them compacted (CNM-I15). |
| stop | Interrupt the running turn; the oldest unanswered turn closes with the stop marker (CNM-C3). |
| pin | Hold a claude account slot on a session (CNM-I17). |
| leave | Stop being a participant of a conversation; nothing of it is erased (CNM-I20). |
| hide | Set a conversation that no person participates in any more to deleted, keeping who and when (CNM-I22). |
| retract | Mark a person's message, what follows it, and the turns it reaches as taken back (CNM-I23). |
| name-draft | Give the name draft for saving a statement the agent ran in a turn: the turn's question as asked (CNM-I25). |

### Other terms

- **Session**: the conversation unit of one user and space. Per (email, space): at most one active THREAD per thread, any number of PR.
- **Conversation slot**: the claude account slot the orchestrator conversation session pinned on its first turn, held on the session (CNM-I17).
- **Turn**: one USER question + one ASSISTANT answer inside a session; in-flight until the answer time is filled. One record holds question, answer, tool history, CLAUDE.md snapshot reference and posting tracking.
- **System action turn**: a turn record of a PR workspace action (`[approve]`, `[open]`, `[abort]`) in the form of a natural-language turn. Its question text starts with a system action prefix (CNM-I7). Nothing records new ones (the person workspace that did is retired); recorded ones stay in `/history`.
- **Anchor message (anchor turn)**: the hidden turn record that carries the bot's first message name of a PR workspace's thread as its own message name. Its question text is `[pr-thread-anchor] <workspace id>`. The latest anchor decides which thread the workspace's DMs go to.
- **CLAUDE.md snapshot**: the content-addressed append-only body of the session's deployment's own CLAUDE.md as of the question, under its SHA-256 hex digest. Taken only for a session that names a deployment (CNM-I5); a conversation's turns carry none.
- **Summary**: the previous-conversation summary record that `/compact` produced. When the next compact runs it is marked compacted and excluded from context.
- **User context**: the per-email persistent record, kept after a restart. It holds the live-tool-progress preference and the memory the person picked for their conversations. Its internal-quvi link and user id fields are not read (`quvi_link` §5) and no credential is there. Its project and version fields are vestigial (§5).
- **Chat principal**: the user and space persistence records, the user keyed by `users/<email>` (CNM-I16a) and the space by its `dm/<id>` name (`chat_delivery`). A person's DM space is held on their user record. A roster-created `users/<email>` record for someone who never used Chat is absorbed and deleted by the Chat record when that person's Chat event arrives (CNM-I16a).
- **/resume chain**: sessions each linked to its parent; the LLM context read walks up it, adding earlier sessions' turns to the history (depth ≤ 10).
- **Stop stash**: on a stop-request interrupt (the chat screen's button or Esc, formerly `/stop`), the preceding unanswered turn's text, image paths and the time it began waiting are kept on the session; the next natural-language message merges with them and re-runs (30-minute TTL).
- **First-turn cutoff**: the boundary by which prior-context restoration decides what is "this workspace's turn": the first natural-language turn's ask time, stamped onto the workspace (legacy fallback: creation time minus 60 seconds).
- **Participant**: a member of a conversation — a person, or an agent; a person who left is not one (CNM-I20).

## 3. Invariants

#### CNM-I1 · A session is per (email, space); kind splits THREAD from PR
- **Applies to**: sessions, by kind
- **Rule**: THREAD — a thread's own conversation, keyed by its thread id (at most 64 characters) — has at most one active per (email, space, thread); a thread whose open session is in a space the person has left is moved to their current space when it is next looked up there, rather than given a second one — a run continuing its conversation does the same, and when the person already has a session in that thread there, the run's own ends and that one takes its seed (ADR sbugm9); PR has no unique constraint, so several can be active. A message in 이전 대화 — thread `main`, or a reply under a plain question stored there before q-play#808 — goes to 이전 대화's THREAD session under `main` (q-play#808); a message in any other thread no thread handler took — a conversation thread (`conv-…`), a thread under a card from before ADR 7kq2vd, a notice or work thread (`gw-…`) — goes to that thread's own session, so its own sandbox; `/clear` and stop act on the conversation of the place they are sent from (ADR qp0072, ADR qp0161).
- **Why**: a thread's conversation is one context and must converge to one; PR is an independent narrative per workspace, in parallel 1:1. One unique rule for both would block multiple PRs.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CNM-I1a · A THREAD session carries no project and version
- **Applies to**: a THREAD session
- **Rule**: a conversation session is opened with both empty; the conversation clones what it needs. Older sessions keep their values, and a `/resume` of one carries them onto the resumed session.
- **Why**: the conversation names its own target in the request, so nothing is mounted or kept on the session. That the two may be empty is a manual-migration contract (the NOT NULL was dropped by hand).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CNM-I1b · A session's effort level is `high` and unchangeable
- **Applies to**: a session
- **Rule**: the level is `high` from the moment the session opens, and nothing a person can do changes it. It goes into every turn's environment; the chat composer's status line shows it, with no control behind it. A session given another level before the command's removal keeps it until it ends.
- **Why**: the per-session change command, folded into `/config`, was removed with `/config` and nothing replaced it; `high` was chosen as the default (q-play#608). A way to change it is a change of its own (ADR 1waich · ADR vd1z5f).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CNM-I2 · Slashes drive a conversation's session lifecycle
- **Applies to**: session start and end
- **Rule**: `/clear` ends the active session of the place it is sent from and opens a new one carrying the ended one's setup (repositories, MCP, memory, skills) — it starts what was said over, not what the person picked; `/resume` does so for 이전 대화, naming the session it continues (q-play#808: both open a THREAD session under `main`). A PR session ends with its workspace's abort/merge. A THREAD session is never reopened; `/resume` opens a new one continuing it.
- **Why**: who ends a session is its meaning boundary — read-only ends when the person starts over, PR when that PR closes.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CNM-I3 · One turn is one record, filled in two stages
- **Applies to**: a turn record
- **Rule**: the question insert (no answer time yet), the tool history written call by call while the turn runs (CNM-I14), then the answer update. A record with no answer time is in-flight; it is complete once answer text and answer time are filled.
- **Why**: a turn is asynchronous, so question arrival and answer collection are separate. A conversation turn's answer fills every turn of that session asked before the answer and still unanswered — except a message still waiting for a place in the turn pool, which has not reached the session — since a message sent during a turn joins that turn and has no answer of its own (ADR qp0154 · ADR vd1z5f).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CNM-I4 · Re-recording under one message name converges to one record
- **Applies to**: recording a question
- **Rule**: a turn's chat message name is UNIQUE; recording a question under a message name already present returns the existing turn instead of inserting.
- **Why**: the earlier Google Chat webhook retried, so a question could arrive twice — only idempotent storage prevents duplicate turns. Screen input carries the stored message name (CCH-I13), so it has the same property (ADR vd1z5f).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CNM-I5 · A CLAUDE.md snapshot is stored once, keyed by SHA-256
- **Applies to**: the CLAUDE.md snapshot
- **Rule**: a snapshot is stored once, keyed by its `SHA-256` hex digest, and a turn holds only that key. One row per body, race-safe by an insert that ignores a conflict followed by a re-read. A snapshot is taken only when the turn's session names a project and version, and is that deployment's own CLAUDE.md (none if the file is missing or unreadable). A new conversation turn holds no snapshot key (CNM-I1a), and the conversation's own rules file — the orchestrator's CLAUDE.md in its sandbox — is snapshotted nowhere.
- **Why**: embedding the same CLAUDE.md whole in every turn makes storage explode — content-addressing removes 95%, and even if the file is edited later, "what instructions this turn answered under" remains. The snapshot reads the deployment tree a session names; once conversations stopped naming one there was nothing to read, and the conversation's own rules file was never wired in — kept as the code stands (ADR vd1z5f · ADR 1waich).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CNM-I6 · The CLAUDE.md snapshot store is append-only
- **Applies to**: the snapshot store
- **Rule**: there is no operation anywhere that deletes a snapshot, so deletion cannot be called even by mistake.
- **Why**: a turn references a snapshot by foreign key, so deleting one destroys history integrity — the possibility is removed, not merely left unused (ADR vd1z5f).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CNM-I7 · System actions and anchors carry a system action prefix
- **Applies to**: system action and anchor turns
- **Rule**: they are stored as turn records in the form of natural-language turns, but their question text starts with a system action prefix so they are excluded automatically. A prefixed record leaks into none of LLM context reads, fresh-session prior-turn restoration, or the `/resume` preview — its answer is filled with result text, so the "answered" condition alone does not filter it, and every reading side must state the prefix exclusion.
- **Why**: operational monitoring wants these actions in the `/history` timeline, but they must not leak into plan context or the PR body narrative — one table and one prefix satisfy both.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CNM-I8 · A thread's workspace is the id its anchor turn carries
- **Applies to**: routing a PR thread reply
- **Rule**: the anchor turn that carries the bot's first message name as its own message name locks the thread and the workspace together; a thread reply finds that record by a message-name prefix match plus the session's email (cross-user blocked) and is answered with the retirement notice. The abandoned user-level mode and current-workspace pointers are not used for routing.
- **Why**: several parallel PR threads of one user collide on a single user-level pointer — routing state binds to the thread, not the user.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CNM-I9 · Only THREAD natural-language turns carry no workspace id
- **Applies to**: the workspace id on a turn
- **Rule**: only conversation (THREAD, formerly READ_ONLY) natural-language turns carry no workspace id; PR-mode natural-language turns and system actions and anchors recorded in a PR session are stamped with it (exclusion from LLM context is by the prefix, not the stamp).
- **Why**: with several PR workspaces alive in one session, a key is needed to narrow the PR body and prior context to the workspace. A plain string (CNM-A7) avoids lazy-load side effects.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CNM-I10 · A THREAD session's LLM context holds only non-system, unstamped turns
- **Applies to**: a THREAD session's LLM context
- **Rule**: only non-system turns that carry no workspace id; the read excludes system turns and workspace-stamped turns explicitly, both.
- **Why**: even if a PR-mode turn is mixed into a session (legacy or a post-hoc stamp), a PR plan must not leak into a read-only answer — a second line of defense beyond kind separation.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CNM-I11 · A `/resume` session sums ancestors to depth 10
- **Applies to**: a `/resume` session's context
- **Rule**: a `/resume` session sums the turns and summaries of previous sessions along the parent chain, capped at depth 10: the walk goes self→parent, collects at most 10 session ids and guards against cycles.
- **Why**: "ask on from yesterday's analysis" needs the previous session's context to follow, but a cyclic or malicious chain must not walk back indefinitely, so it is cut at a window.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CNM-I13 · The restoration cutoff is the stamped first-turn ask time
- **Applies to**: prior-turn restoration
- **Rule**: the cutoff is the stamped first-turn ask time (or creation time minus 60 seconds if none), and only turns whose answer time is filled are prefixed. The question is recorded before the workspace starts, so its ask time can precede the creation time; hence the first natural-language turn's ask time is stamped.
- **Why**: a cutoff at "ask time at or after creation time" drops the very first turn that triggered the workspace, and widening it indefinitely mixes in earlier exploratory queries as noise — a stamp fixes the boundary even as the git clone time varies.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CNM-I14 · Tool calls keep order and duplicates, with 3-state success
- **Applies to**: a turn's tool history
- **Rule**: tool calls are stored as jsonb in order with duplicates, and each call's success is 3-state: success / failure / not collected. Not collected = old data or in progress, success = the result arrived with no error flag, failure = it arrived with one. A call is written when it starts, as not collected, with its start time; its end sets success or failure, its end time and, for a failure, the failure's code. A call that was stopped by a person or by its time limit says which. A turn that is still open therefore shows which tools were called, how many times, and which is still running. If even one failed, a `⚠️` summary is persisted on the first line of the answer body. A call's input and output are not part of the tool history. They are kept as the Node's body the way quvi-data keeps a Generation's: they are erased with the turn under the deployment's retention (TR-C5), and they open under the turn's scope check (TR-I22). A data tool's result is stored as it arrived, already masked by the data surface under the caller's Access Rules; the output of any other tool is stored as it was produced, with no masking of its own. What the chat screen unfolds of a call is a display cut (ADR qp0169) and does not limit what is kept.
- **Why**: throwing away blocks and failures means the user has to press with "머함?" before the block surfaces — success must be embedded in the record and failure forced into the answer body so `/history` and the chat agree. Not deduplicating preserves the trace of "the same file was looked at several times".

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CNM-I15 · Compacted turns leave LLM context but stay stored
- **Applies to**: compacted turns and summaries
- **Rule**: they are marked compacted. The LLM context read and the active-summary read see only what is not compacted; a trace read (control-plane's qplay-trace skill, ADR qp0176) sees everything, compacted included.
- **Why**: compact shrinks the context window, not history — removed only from LLM input, with the audit record preserved.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CNM-I16 · Chat user and space are keyed by Google's resource name
- **Applies to**: chat user and space keys
- **Rule**: the key is Google's resource name; a person's DM space is stored on their user record, not a separate file.
- **Why**: the DM mapping duplicated the chat user record already in the DB, and a file is awkward to sync across deployments — one field makes a proactive send one DB lookup.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CNM-I16a · One person has one chat user record `users/<email>`
- **Applies to**: a person's chat user record
- **Rule**: one person (email) has one chat user record, keyed `users/<lower-cased email>`. The roster creates it; the space is attached the first time it is needed.
- **Why**: several lookups pick the first record by email, so a second record for the same person got picked without a DM (q-play#324, q-play#354). This key replaced the Google Chat ids that keyed some records, and the roster-into-Chat record merge went with them (ADR f6kc2w). Decision basis: ADR qp0007 §4.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CNM-I17 · A conversation session pins its claude account slot
- **Applies to**: a conversation session's slot
- **Rule**: an orchestrator conversation session pins the claude account slot on its first turn; later turns ride it. If the pinned slot is rate-limited, has expired auth or is manually paused, the session moves to another slot, copying its session file there to continue `--resume`; if the copy fails it starts a new session on the new slot. If there is no slot to move to (assignment returns the same slot), it stays. Pinning is per session, unlike a one-off invocation's per-call choice.
- **Why**: a conversation's `--resume` record lives only in that slot's directory (ADR qp0003), and the sandbox mounts only the assigned slot (ADR qp0003 decision 6, `claude_agent_harness` I18); a slot change between turns leaves resume unable to find the session. Same rule as a PR workspace's slot, except that on a failed copy a PR stays on the rate-limited slot while a conversation starts anew — it is not an editing context and loses little by being cut. Decision ADR qp0028.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CNM-I17a · An admin can move a pinned slot by hand, not while it runs
- **Applies to**: moving a pinned slot by hand
- **Rule**: an admin can move conversation sessions' pinned slot by hand from the claude account screen, one or many at once. A refused session is skipped and named with its reason; the rest are moved. The move changes only the pinned slot; the sandbox is replaced at the session's next turn and its volume kept, so the conversation continues. The admin's choice wins over the assignment rule: a paused or rate-limited target is allowed, and CNM-I17 then moves the session on at its next turn. The move is refused while this app slot streams or prepares a turn of the session, while the session itself says it is running, asking or holding a turn or has background work, and when its running sandbox does not answer. A forced move — the admin ticks it and confirms — still refuses the first two (a running turn) but moves a session with background work or a held turn, or whose sandbox does not answer, removing its sandbox at once and ending that work; the answer counts how many moved that way.
- **Why**: a message joining a running turn rides the pinned slot, so a slot changed under it replaces the sandbox and ends the turn, and background work with it. Decision ADR qm99yp. Forced move: background work that could not be stopped kept sessions on a limited account (ADR b7tq4k). The app makes the same move on its own as an account fills: `claude_agent_harness` I21. A batch of moves finds its sessions' old transcripts in one listing of each old slot and moves a few sessions at a time (ADR one3z8).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CNM-I17b · A conversation session runs the admin-picked model, else its slot's
- **Applies to**: a conversation session's model
- **Rule**: a conversation session runs with the model an admin picked for it on the same screen, else its pinned slot's; the pick survives a slot move. One or many at once, as CNM-I17a; clearing it puts the session back on its slot's. It is read at every turn, so it reaches the session at its next turn with nothing replaced, and a running session is not refused. A model the session's account does not list is refused for it.
- **Why**: a model is a cost and quality choice per conversation as much as per account (ADR 7sfp0w).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CNM-I18 · The turn record is read only, and what is read is not copied
- **Applies to**: every reading of a turn record, tool history included
- **Rule**: a reading never edits a turn record or runs a recorded call again. What a reader sees stays in that reader's own screen or answer: it is not stored again in a ticket, a comment, a notification or another conversation. The record is read across people only by control-plane, read only (ADR qp0176).
- **Why**: a turn's questions, answers and tool calls can carry customer data. One owner and one reading path keep who may see it, and for how long, in one place.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CNM-I19 · A conversation is shown only to its participants
- **Applies to**: a conversation, its items and its files
- **Rule**: they are shown only to the people among its participants. Anyone else, one who left included, is answered as for a conversation that is not there.
- **Why**: not stated

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/session/SessionController.java` · `quvi-agent/src/main/java/com/daquv/quviagent/session/SessionService.java` · `quvi-agent/src/main/java/com/daquv/quviagent/store/DbSessionStore.java`
- **Tests**: none
<!-- /generated -->

#### CNM-I20 · A participant may leave
- **Applies to**: a person leaving a conversation
- **Rule**: a person may leave a conversation with an agent and a group chat; a 1:1 and a Notice Room are not left (MSG-I17, MSG-I20). From then on they are not one of its participants: it is not in their list, brings them no message, push, toast or count, and reading it answers them as anyone not of it (CNM-I19).
- **Why**: leaving stops what comes, which hiding would not (ADR h7lq2v).

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/session/SessionService.java` · `quvi-agent/src/main/java/com/daquv/quviagent/store/DbSessionStore.java`
- **Tests**: none
<!-- /generated -->

#### CNM-I21 · A message or a leaving is told to every participant's open screens at once
- **Applies to**: a conversation's open screens
- **Rule**: a message sent or changed, and someone's leaving, is told at once to the open screens of every participant — the one who left too.
- **Why**: not stated

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/store/DbSessionStore.java` · `quvi-agent/src/main/java/com/daquv/quviagent/store/SessionFeed.java`
- **Tests**: none
<!-- /generated -->

#### CNM-I22 · A person's "delete conversation" is leaving it; the last one out hides it
- **When**: a participant deletes a conversation
- **Rule**:
  - the person leaves it (CNM-I20): it leaves their list, a direct address answers them as for a conversation that is not
    there (CNM-I19), and nothing they send attaches to it. The other participants keep it whole.
  - when no person participates any more, hide it: it takes no new turn, from anyone, ever again (it does not revive). Its
    conversation record, messages, turns and nodes stay; the files of its workspace stay until their retention from the last
    activity ends them, as for any conversation.
  - who hid it and when stay on the conversation apart from its end time, and every deletion is an Audit Log line naming
    the person and whether they left or hid it.
  - the live session and the sandbox's container a hidden conversation held are let go, since nothing can use them again;
    a turn still running is not stopped (hiding is about the person's screens) and its container goes by the sandbox's idle
    sweep.
- **See**: CV-I10 (the same act in quvi-data, for a conversation of one person)
- **Why**: physical deletion breaks the append-only record and the audit and cannot be undone. With several people,
  one person's delete cannot take the conversation from the others, so it is that person's leaving; hiding for all is
  what remains when nobody is left. The actor must be recorded before the state, since the state alone cannot say who.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/session/SessionService.java` · `quvi-agent/src/main/java/com/daquv/quviagent/store/DbSessionStore.java`
- **Tests**: none
<!-- /generated -->

#### CNM-I23 · Editing a question takes back the screen and the next context at the same place
- **When**: a person edits a message of theirs
- **Rule**:
  - retract that message and everything after it, then the edited text is sent as any message is (it starts or joins a
    turn by the same path). There is no separate edit channel.
  - a message that opened a turn, or one that called no agent, takes back its turn whole with every later one. A message
    that joined a running turn keeps that turn's question: the screen folds the turn from that message on, and the next
    turn's context keeps that turn as its question alone.
  - taken back is hidden, not erased: rows, bodies, turns and nodes stay. The effect is in two places only — the
    conversation screen folds the taken-back messages into one line and shows none of their nodes, and the next turn's
    context does not have them, even when the live session still held them. Taking back the same place twice marks
    nothing new and keeps the first time; each act is an Audit Log line.
  - a person takes back only their own words: when the place reaches another person's message or turn, refuse. A running
    turn in the taken-back part is stopped before the edited text is sent, so the text never joins the turn it replaces.
  - an orchestrator whose conversation record the agent cannot rebuild cannot cut its context, so on it the edit is refused.
- **See**: CV-I11 · CV-C5 (the same in quvi-data) · CNM-I19
- **Why**: the conversation lives in two places, the screen's entries and the record the next turn's context is built
  from. Cutting one leaves the model remembering what left the screen, or the reverse. Taking back another person's
  words would rewrite their conversation.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/adapter/nativeloop/NativeLoopSession.java` · `quvi-agent/src/main/java/com/daquv/quviagent/session/SessionService.java` · `quvi-agent/src/main/java/com/daquv/quviagent/store/DbSessionStore.java`
- **Tests**: none
<!-- /generated -->

#### CNM-I25 · A Saved SQL name draft is the turn's question as asked
- **When**: a person opens the save dialog on a statement the agent ran with `ExecuteSql` in a turn of a conversation
- **Rule**:
  - name-draft it as the turn's question as the person asked it, cut to the Saved SQL name's length. No model is
    called and nothing in quvi-data is asked; the draft never blocks the save.
  - the other tabs keep their drafts: an answer table's is its question, a statement opened by hand has none.
- **See**: CNM-I19
- **Why**: a name the person edits needs no model call: the dialog opens at once and costs nothing, and the person,
  who knows what they asked, writes the name a later reader needs. A rewritten question was a sentence the product
  composed with two model calls per statement, for a draft the person replaces anyway.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-web/frontend/src/session/workspace/sidebar-saved-sql.ts`
- **Tests**: none
<!-- /generated -->

#### CNM-I26 · A picture is a thumbnail that opens as every file does
- **Applies to**: a PNG, JPEG, GIF or WebP file a message carries, in a conversation with an agent or a room between people, and one an answer made
- **Rule**:
  - it stands as a thumbnail, for the one who sent it and those who received it, the same after the conversation is opened again. Pressing it shows it large where every other file opens (CNM-I27), not in a window of its own
  - it is read as any file of that conversation or room is, by the person looking: who may not read the file sees its name
  - what is drawn is told from the file's bytes, not from its name. An SVG, a file over 20MB, a picture of more than 50 million pixels and one the browser cannot draw stand as any other file does, by name; pressing a large one still shows it (CNM-I27)
  - a file taken out of the conversation, or whose name another file has since taken, stands by its name
- **See**: CNM-I19 · CNM-I27 · SBX-I8 · SBX-I10 · MSG-C9
- **Why**: a person had to download a picture to know what it was. An SVG may carry a script; a small file can unfold into more than a tab holds, and in a room someone else sent it. The original is drawn small, with no reduced copy kept, so nothing outlives the file.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-web/frontend/src/session/PictureFile.tsx` · `quvi-web/frontend/src/session/picture.ts`
- **Tests**: none
<!-- /generated -->

#### CNM-I27 · Every file opens beside the conversation, and the download is there
- **Applies to**: any file of a conversation with an agent, whoever put it there, and of a room between people
- **Rule**:
  - pressing it opens it in the Canvas, or in the panel beside the room, whatever its kind, and never downloads it. The download is a button at the head of that place, the same spot for every kind. It is read as any file of that conversation or room is, by the person looking
  - Markdown is drawn as an answer is, a CSV or TSV as a workbook's sheet, and any other file whose bytes are text as that text, whatever its name. Only the first part of a long one is read and drawn
  - an HTML page that the conversation's agent made is the draft of CW-I26. Any other — attached, received in a room, or of another conversation — runs in a frame of the same sandbox and policy that is given no host: it can ask for no tool and save no file. An attached page is drawn with the styles, scripts, pictures and fonts it calls by a relative address in the folder it was unpacked with, and with nothing from outside that folder; pictures too large together for the frame are drawn smaller, and how many files still did not fit is said
  - a saved mail (.eml, .msg) is shown as its subject, who sent it to whom and when, the names of what came with it, and its body with the pictures that came inside it, in the same frame with no script allowed
  - a zip is shown as the names and sizes of what it holds, the first 2000 of them, without unpacking it; one with a password shows them too, and says so
  - a PDF, and a Word or PowerPoint file turned into one (SBX-I21), is drawn page by page, only the pages near the screen, and a large PDF is read from the server by the parts those pages need, all of them of one version of the file. A workbook is drawn as a table for each visible sheet, at most its first 1000 rows and 100 columns, with the values as Excel shows them
  - a picture too large for the screen to unfold (over 20MB or 50 million pixels) is drawn from a copy the server makes smaller for that reading and does not keep, and that is said above it
  - a HEIC picture, which an iPhone takes and most browsers cannot draw, is turned into one by the screen itself, in a worker held as the one of a Hangul document is; one over 4096 pixels on its long side is drawn smaller, and that is said
  - a video or sound file plays where it opens, with the browser's own controls and never by itself. What it is is told from its bytes; one the browser cannot play says so, and so does one whose sound it plays without the picture
  - a Hangul document (.hwp, .hwpx) is drawn page by page as it is laid out — tables, pictures, headers, columns — the same in every deployment, with or without a sandbox: the screen itself reads it, in a worker that has no origin, no network and no storage, and that is ended when the document is left or does not finish in time. Its pages stand as pictures with the words over them to select. A font the reader's device does not have is drawn in one it has. It is shown, not edited
  - what is shown can be copied. A file that is text, a CSV or TSV among them, has one button that copies it as it is written, not as it is drawn; where only the first part was read it copies that part and says so. Select-all pressed in the file takes the file, not the screen around it, and says so where that is only the pages near the screen. Cells of a sheet are copied without the row numbers and column letters, so that they keep their places in a spreadsheet. The desktop app offers the copy on a right-click, as a browser does
  - what is left out is said above it: the rest of a long file, rows past the range, charts and pictures of a sheet, a formula saved without its value, a font a Word or PowerPoint file asks for that the server has neither itself nor in one of the same widths, by name, and the layout where the deployment can turn no document into pages, which shows the text alone
  - one that is locked by a password, broken or not what its name says, over a size the deployment set (`attachment-limits`, CW-I21; none at first), over 50MB for a Hangul document on a phone, too heavy to open, or gone shows that reason, and one of a kind that cannot be shown says so; both with the file's name, its size and the download
  - nothing a document carries runs or is fetched: no macro, script, form, link or outside picture. A picture a Markdown file points at is its name, and its links open only when pressed. No document leaves the deployment, and what the viewer needs is served by it
- **See**: CNM-I26 · CW-I26 · QAP-I17 · SBX-I21 · SBX-I8 · MSG-C9
- **Why**: a person had to download a document to know what it was, which a phone or a locked-down PC may not do. When only some kinds opened, two cards that looked the same did different things, and nobody could tell which before pressing; one place that always opens and holds the download leaves nothing to guess. Hangul is what Korean offices and authorities send, and the converter of SBX-I21 does not read it; read in the browser, it opens at a site that has no container runtime too. A draft's host runs reads as the person without asking, which is for a page their own agent wrote, not for one that came from elsewhere. The file is someone else's, so it is parsed where it can reach nothing (SBX-I21, or the worker of its own), and a part that is missing without a word would be read as the whole. A file is refused for what opening it takes, not for its size: a size limit turned away files that open well, and each kind has a way to be shown that does not hold the whole of it.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/session/PreviewResponses.java` · `quvi-agent/src/main/java/com/daquv/quviagent/workspace/FilePreviews.java` · `quvi-agent/src/main/java/com/daquv/quviagent/workspace/SheetDates.java` · `quvi-agent/src/main/java/com/daquv/quviagent/workspace/SheetPreviews.java` · `quvi-desktop/src/main/contextMenu.ts` · `quvi-web/frontend/src/messages/RoomPanels.tsx` · `quvi-web/frontend/src/session/ResultFile.tsx` · `quvi-web/frontend/src/session/canvas/CanvasPane.tsx` · `quvi-web/frontend/src/session/document/DocumentPages.tsx` · `quvi-web/frontend/src/session/document/FileView.tsx` · `quvi-web/frontend/src/session/document/HangulPages.tsx` · `quvi-web/frontend/src/session/document/PdfPages.tsx` · `quvi-web/frontend/src/session/document/SheetBook.tsx` · `quvi-web/frontend/src/session/document/copying.tsx` · `quvi-web/frontend/src/session/document/document.ts` · `quvi-web/frontend/src/session/document/hangul.worker.ts` · `quvi-web/frontend/src/session/document/hangulDocument.ts` · `quvi-web/frontend/src/session/document/plainFile.ts` · `quvi-web/frontend/src/session/document/reads.ts` · `quvi-web/src/main/java/com/daquv/quviweb/apps/ConfinedWorkers.java`
- **Tests**: none
<!-- /generated -->

#### CNM-I28 · A changed file shows what changed since the version before
- **Applies to**: a file of `outputs/` open in the Canvas that has an earlier version (SBX-I23), for the person who made the conversation. A PDF, a Word or PowerPoint file, a workbook, a CSV or TSV, and a file drawn as text or Markdown
- **Rule**:
  - one button in the Canvas marks, in the file as it is drawn, what differs from its last earlier version, and says how many places there are, with a step to the next and the one before. Pressing it again leaves the file as it was. It is not on by itself
  - on a page the words that are new or different are marked, and a place where words only went is marked with what stood there. In a sheet the cells whose shown value differs are marked, each with its earlier value, and rows, columns and sheets that went are named above it. In a text the lines that came and went stand together
  - what is compared is the text or the shown values, no more: a change of format, picture, chart or form field is not found, and where no text differs it says that instead of saying the files are the same
  - it compares the same part that is drawn (CNM-I27). Where that is only the first part of either version it says so, and what a change before it pushed past that end, or pulled in from there, is called neither removed nor new. When the earlier version cannot be read, or is not read in the same shape, the file is drawn as it is, and that is said
  - a file open in the Canvas is read again when a later answer changes it, so what stands there is always the newest
- **Does not cover**: a Hangul document, a page, a picture, a video or sound file. The button is not there
- **See**: CNM-I27 · SBX-I23 · CW-I26
- **Why**: a person who asked for one change had to read the whole document again to know that it was made and that nothing else was. The agent's own account of what it did is not evidence of it.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-web/frontend/src/session/canvas/CanvasPane.tsx` · `quvi-web/frontend/src/session/document/ChangeBar.tsx` · `quvi-web/frontend/src/session/document/FileView.tsx` · `quvi-web/frontend/src/session/document/changes.ts`
- **Tests**: none
<!-- /generated -->

#### CNM-I29 · A whiteboard opens as one, and what a person draws on it is saved into the conversation
- **Applies to**: an Excalidraw file (`.excalidraw`) opened where CNM-I27 opens it
- **Rule**:
  - it is drawn as the whiteboard it is. The person whose conversation it is changes it there by hand and saves it with a button or Ctrl+S; nothing is saved before that, and the screen says when something is not. In a room, in another conversation, on a phone and in an earlier version it is only shown
  - a save goes over the file only as the person last read it. Where the file changed since, the save is refused, and the screen reads the file again, merges and saves
  - a merge keeps what either side changed, shape by shape and, within a shape, by what was changed (place, size, words, colour). Where both changed the same, the person's stands, the number of such shapes is told, and once saved the other's version is among the earlier ones. A shape one side deleted and the other changed stays. The open whiteboard takes in what an answer changed in the same way, without a reload and without breaking off a stroke or a word the person is in the middle of
  - an attached file is never written over: the first save puts a new file under `outputs/`, which is then what stands open, and the attachment says that there is one. A saved result keeps its earlier version by SBX-I23
  - the agent is told, in its next turn, which files stand as the person saved them
  - what is not saved outlives the closed panel and another file opened, as long as the page is not left, and leaving the page asks first
  - nothing of it leaves the deployment: the editor, its fonts and its pictures are served by it, an embedded page or video is a box with its address, and the library's own links to its makers' sites are not there. What draws it is fetched when the first whiteboard is opened, not before
- **Does not cover**: two people at one whiteboard at the same time, and a drawing of another product, which is a picture or a file here
- **See**: CNM-I27 · SBX-I12 · SBX-I23 · SBX-I27 · CW-I21
- **Why**: a drawing seen only as JSON is not seen, and one that must be downloaded, changed elsewhere and attached again leaves two files and no way to tell which is meant. A person draws for minutes while an answer that changes the same file ends in seconds, so the rule cannot be that the last one to write wins (ADR [k7wbx3](../adr/k7wbx3-a-whiteboard-is-an-excalidraw-file-merged-shape-by-shape.md)).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CNM-I30 · What is answered in an agent conversation is quoted as text
- **When**: a person picks a message of a conversation with an agent to answer it
- **Rule**:
  - its words are put before what the person is writing, each line led by `> ` and an empty line after, without their markup and 200 characters at most. A quote already there is replaced
  - where the person has selected words of that one message, only those are quoted, and its menu copies only those
  - until it is sent it stands as one line at the top of the message box, apart from the person's own words: they may unfold it to read the whole and remove it, not rewrite it
  - it is part of the message: the agent reads it, and it stands as sent, whatever becomes of the message it came from. An `@` that leads a name is dropped from it, so a quote calls no one
  - the screen draws a message that begins with such a quote as the quote and the words under it
- **See**: MSG-I11 (a reply between people copies nothing)
- **Why**: the agent works from the text of the conversation, so a pointer would tell it nothing (ADR qv7t3n).

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-web/frontend/src/session/chat/bubbleMenu.tsx` · `quvi-web/frontend/src/session/chat/quote.tsx`
- **Tests**: none
<!-- /generated -->

#### CNM-I31 · One answer may stand as several bubbles
- **Applies to**: an answer of the agent, in a conversation with it, in one with several people and in a room
- **Rule**:
  - an answer is written short first, and a short one is one bubble
  - an answer to separate things the person said, such as words that joined while the agent worked, or with news unrelated to the rest, has one bubble for each. These are not parted further, so their number is the number of those things
  - an answer to one matter that is long even so is parted where its role changes: the conclusion, the grounds or details, and what is proposed or needs the person to confirm or decide. Three bubbles at most
  - the agent decides where, as it writes. Length, a heading or a paragraph alone parts nothing, no further call to a model is made for it, and a table, code, a numbered list or the draft of a mail or document is not parted in the middle
  - the parts stand close together, less round where they meet, so they read as one answer. Each is a bubble of its own while the answer comes in, once it ended and when the conversation is opened again. A bubble that stood does not change when the next begins
  - it is still one answer: it is stored and sent as one, has one time, is one unread thing and one result, and its files, tables and data stand once. Where it is read as one text — a preview, a list, a notification, the title, words read aloud, what another conversation is told — the parts are an empty line apart
  - copying takes the whole answer, and there is one copy control. Quoting (CNM-I30) takes the bubble it was asked of
  - the mark the agent parts with never reaches a person, not in part while the answer comes in. Inside code it is ordinary text
- **Does not cover**: whether the agent keeps to this every time. The screen draws what the agent marked: it neither parts an answer the agent did not nor puts together one it parted too often
- **See**: CNM-I30 · SBS-C10
- **Why**: words sent while the agent works are answered in the same answer, and two answers in one bubble read as one, so the second is missed. In a long answer the question at its end is missed the same way. With several matters, parts by role would hide where the next matter begins. Only the one who writes the answer knows where one matter ends: a rule on headings or empty lines would cut one matter to pieces, and asking a model again would add its cost and wait to every answer.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/store/AnswerBubbles.java` · `quvi-agent/src/main/resources/prompts/nativeloop.system.prompt` · `quvi-agent/src/main/resources/prompts/orchestrator.instructions.prompt` · `quvi-web/frontend/src/messages/RoomWords.tsx` · `quvi-web/frontend/src/session/SessionScreen.tsx` · `quvi-web/frontend/src/session/data/answer-bubbles.ts`
- **Tests**: none
<!-- /generated -->

## 4. Contracts

#### CNM-C1 · Session issuance
- **Applies to**: opening a session
- **Rule**: three entries split kind and parent. A plain read-only open has no parent (project and version may both be empty in an orchestrator conversation, CNM-I1a); a resumed read-only open, entered by `/resume`, carries the original session id as parent; a PR open is the PR kind. Both read-only entries first end the active read-only session, and on a concurrent race catch the constraint violation and reuse the existing active one. The effort level is `high` at creation. (Which chat thread a session is bound to belongs to `chat_delivery`.)
- **Why**: to avoid a partial unique index collision.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CNM-C2 · Turn storage — recording a question
- **Applies to**: recording a question
- **Rule**: input: chat message name, speaker, space, session, text, optionally a workspace id. It opens the question as a turn record with no answer time. Side effects: ① a duplicate message name returns the existing turn (idempotent), ② the chat space and chat user records are upserted, ③ if the session names a project and version, that deployment's CLAUDE.md as of the question is stored deduplicated and the turn holds its key (a conversation turn holds none, CNM-I5), ④ a passed workspace id is stamped as a PR-mode turn (none means a conversation turn or a system one). A storage failure is swallowed and an empty result returned.
- **Why**: a storage failure must not block the turn.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CNM-C3 · Turn answer — filling open questions, or closing the oldest
- **Applies to**: filling a turn's answer; stopping
- **Rule**: it fills answer text and answer time; the tool history was written call by call while the turn ran (CNM-I14). A conversation turn's answer fills every turn of the session asked before it and still unanswered — the question that started the turn and the messages that joined it (CNM-I3). A message taken in but still waiting for a place in the slot's turn pool has joined nothing: no other turn's answer fills it, and a turn the session starts on its own records its own question (q-play#1237). Stopping a turn closes only the oldest unanswered turn, with the stop marker as its answer. The tool history keeps order and duplicates plus the 3-state success (CNM-I14).
- **Why**: not stated

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CNM-C4 · System action — recording one
- **Applies to**: recording a system action
- **Rule**: a thin wrapper over recording a question. The text must start with one of the system action prefixes; it joins the timeline as a natural-language turn does while the prefix excludes it from the LLM. The async flow fills the result and tools by naming that turn.
- **Why**: not stated

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CNM-C5 · Anchor recording
- **Applies to**: anchors; resolving thread and workspace
- **Rule**: input: session, the bot's first message name, workspace id. It creates a hidden turn with that message name (UNIQUE), question text `[pr-thread-anchor] <workspace id>` and no CLAUDE.md snapshot. An existing anchor with the same message name is skipped (re-entry defense). Beyond that it has no side effects, this record is the single truth of the thread↔workspace lock *for that thread*. One workspace may accumulate several anchors, one per resume. **Resolving the current PR thread** from a workspace returns the latest anchor's thread as the delivery target (falling back to the `pr-<subdomain>` key if there is no anchor). **Resolving a workspace from a thread** takes that anchor's workspace id by thread name → message-name prefix conversion (`chat_delivery` I5) plus email matching (verifying activeness is the caller's job).
- **Why**: not stated

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CNM-C6 · LLM context read
- **Applies to**: the LLM context read
- **Rule**: input: the session and a limit. Output: the most recent N non-compacted turns of the parent chain (depth ≤ 10) plus all summaries, as history items (USER/ASSISTANT/SYSTEM) in time order. System turns and workspace-stamped turns are excluded. Conversation turns skip this read (CNM-A12).
- **Why**: no PR plan may leak into a conversation's context.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CNM-C7 · CLAUDE.md snapshot — get-or-store
- **Applies to**: storing a snapshot
- **Rule**: input: the body. It guarantees one stored copy under the body's `SHA-256` digest and returns it: look up by digest (usually a hit) → else insert ignoring a conflict → re-read, which on a race picks up the other transaction's row. No delete (CNM-I6).
- **Why**: not stated

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CNM-C8 · Prior-turn restoration
- **Applies to**: a fresh claude session
- **Rule**: only on a fresh claude session, **non-system** turns whose answer time is filled after the cutoff (the first-turn stamp, or creation time minus 60 seconds if there is no stamp) — system action prefix records excluded, CNM-I7 — are attached before the query as a `<이전 대화>…</이전 대화>` block. This prefix is at the narrative level; it is a PR workspace's edit turn.
- **Why**: applied changes are on disk, so claude can re-check them with Read.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CNM-C9 · A conversation that starts over
- **Applies to**: a conversation with a gone or cut transcript
- **Rule**: for a chat conversation whose session had answered turns but whose transcript is not in its sandbox (volume removed after `stopped-ttl`, or a slot move could not copy the session file) or is there but cut, a resume would know only what came after a parent that is gone, as one cut before q-play#1525 does; such a transcript is removed first, walked once per session by each app slot and never on a guess (ADR n15xh9) — it starts a fresh claude session, not silently: before the answer, the conversation shows "⚠️ 이 대화의 작업 공간이 정리돼서 새로 시작했어요. 앞의 대화 내용은 요약해 넘겼지만, 도구 실행 결과와 작업 폴더의 파일은 기억하지 못해요.", and the query is preceded by a `<이전 대화>` block of the session's earlier non-system turns — the last 20 (arbitrary), each answer cut at 1,200 characters — without the question being asked now. A conversation's first turn has none and shows nothing. A trigger's run that starts over in the conversation its trigger keeps is the exception to both: it is meant to start with nothing said before, so no warning is shown and no earlier turns are handed over — the run's own row in the thread says so (`triggered_conversations` I16).
- **Why**: the person has to be told; before, the chat on screen went on while Claude remembered none of it.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CNM-C10 · User persistent state — the live-tool-progress preference
- **Applies to**: the live-tool-progress preference
- **Rule**: reading it returns the global default when the person has set nothing, else the person's own value. It is kept after a restart. The effort level is on the session.
- **Why**: not stated

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

## 5. Intended asymmetries

#### CNM-A1 · Abandoned mode and pointer columns remain in the schema
- **Applies to**: the mode and pointer columns
- **Rule**: nothing maps, reads or writes them. "A schema column not in the code" is intended vestigial state, not drift.
- **Why**: the user-level mode and pointer concept was abandoned when routing moved to thread-level anchors; the columns stayed for compatibility.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CNM-A2 · Effort level on the session, progress preference on the person
- **Applies to**: effort level and progress preference
- **Rule**: preferences being split across two tables is not an inconsistency but a persistence-lifetime decision.
- **Why**: effort is work strength until the session ends, and the progress preference is a persistent taste bound to a person.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CNM-A3 · The old whole-text CLAUDE.md column remains
- **Applies to**: the old CLAUDE.md column
- **Rule**: nothing writes or reads it. Like the pointers above, it is vestigial state, not drift.
- **Why**: the body moved to the content-addressed snapshot store; the column was left for a later migration to drop, which never ran (ADR 1waich).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CNM-A4 · New conversation turns have no snapshot
- **Applies to**: the snapshot key of recent conversation turns
- **Rule**: the snapshot key is empty on every turn of such a session, and the store keeps only what earlier turns wrote — "null on recent turns" is not a failure to record.
- **Why**: not stated

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CNM-A5 · The person's project and version remain in the schema
- **Applies to**: the person's project and version
- **Rule**: nothing writes or reads them; rows keep their last values. Like the mode pointers above, vestigial state, not drift.
- **Why**: they held a per-email target no command sets any more — a conversation clones the deployment tree it needs on its own.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CNM-A6 · System actions and anchors share the turn table
- **Applies to**: system action and anchor records
- **Rule**: the one system action prefix creates the "visible but not leaking" duality. An anchor's question text is `[pr-thread-anchor] …`, so it is invisible to the user too.
- **Why**: operational trace monitoring (on control-plane, ADR qp0176) wants these records, but they must not leak into LLM context.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CNM-A7 · A turn's workspace id is a plain string
- **Applies to**: the workspace id on a turn
- **Rule**: a turn points at a workspace but the relation is deliberately not mapped — "a foreign key without relation mapping" is not a bug.
- **Why**: to avoid a lazy-initialization failure when a lazy proxy is touched outside a transaction.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CNM-A8 · Only the snapshot store has no delete
- **Applies to**: deleting from stores
- **Rule**: everything else can be deleted through its ordinary persistence interface; the snapshot store exposes none, so deletion is blocked at compile time — enforcement of the append-only policy, not an omission.
- **Why**: not stated

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CNM-A9 · The cutoff fallback is creation time minus 60 seconds
- **Applies to**: the cutoff fallback
- **Rule**: only legacy (unstamped) workspaces get the 60-second fallback. The explicit stamp is primary and the time buffer the fallback — not "the buffer number differs between places in the code".
- **Why**: a buffer avoided dropping the first turn (its ask time precedes the creation time); the explicit first-turn stamp then replaced it as more stable against git clone time variation.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CNM-A10 · THREAD has a partial unique index; PR allows many active
- **Applies to**: active sessions per (email, space)
- **Rule**: several active PR sessions in the same (email, space) is normal — 1:1 per workspace. READ_ONLY had an index of its own (one active per (email, space)); q-play#808's contraction dropped it, since none has been opened since q-play#819 (ADR sgq295).
- **Why**: the two modes differ in meaning (a single conversation context per place vs an independent PR narrative).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CNM-A11 · "Not collected" success is a normal value
- **Applies to**: a tool call's success
- **Rule**: it covers old data (from before success was captured) and in-progress calls with no result yet; the render handles both. An empty success is not corruption.
- **Why**: not stated

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CNM-A12 · A conversation turn does not ride the LLM context read
- **Applies to**: an orchestrator conversation turn
- **Rule**: "this session's previous turns are not carried in the query" is not an omission. The `/resume` chain means nothing to the conversation path either — only the LLM context read reads it.
- **Why**: claude's own session (`--resume`) holds the context; the turn in the DB serves auditing, `/history` and filling the answer.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CNM-A13 · Only some conversation sessions pin a slot
- **Applies to**: the pinned slot
- **Rule**: only sessions where an orchestrator conversation turn has run at least once have one; PR sessions have none (PR pins it to the workspace).
- **Why**: not stated

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CNM-A14 · Conversation sessions have no project and version, except old ones
- **Applies to**: project and version on conversation sessions
- **Rule**: sessions opened before conversations stopped naming a project and version keep their values (CNM-I1a); `/history` shows them as before.
- **Why**: not stated

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### CNM-A15 · A system action goes through the ordinary recording path
- **Applies to**: recording a system action
- **Rule**: a thin wrapper, not a separate storage path — *identity of form* with a natural-language turn is the point.
- **Why**: to reuse dedup, the CLAUDE.md snapshot and the insert pattern as natural-language turns do.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

## 6. Out of scope

- **Chat ingress/egress, text format, thread routing** (thread name → message-name prefix conversion, DM/space resolution): governed by `chat_delivery` and `console_chat`. This spec defines only the persistent form of the anchor turn routing *reads* and of the message-name-plus-session-email matching key.
- **The PR workspace record** (creation/abort/merge, its claude session id, the idle TTL): governed by the PR workspace lifecycle; a conversation's preview elsewhere. This spec covers only the workspace-id stamp a turn points at it with and the first-turn cutoff it consumes.
- **The claude invocation mechanism** (query=stdin, the allow/deny tool model, session reset policy, effort env injection): governed by `claude_agent_harness`. This spec covers only how its *output* (turn answers, tool history, the session effort value) is persisted.
- **Live tool-progress rendering**: governed by `claude_agent_harness` (the tool history's display, `claude_agent_harness` §6). This spec covers only the *persistent form* of the result (3-state tool call success, the `⚠️` in the answer body).
- **The orchestrator conversation sandbox, turn execution, gh reads, skills**: the call contract is `claude_agent_harness` (the inside-the-wall conversation entry point); decision ADR qp0028. This spec covers only what stays on the session (no target, the slot, the turn record).
- **Reading the traces.** The app has no viewer of this model across people; control-plane reads it read-only (its qplay-trace skill, ADR qp0176). This spec defines only the data model it depends on.
- **The internal quvi and the MCP configuration attached per turn**: governed by `quvi_link`; a registered MCP server and its consent by `mcp_server`.

## Appendix

### Open questions

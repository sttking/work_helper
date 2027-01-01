# n15xh9. A cut transcript starts over, and a reopen waits for the old CLI — Decision Record

> Date: 2026-11-04
> Decision: A transcript whose chain is cut is taken as lost: at a conversation's message it is removed, and the turn starts over with the earlier turns and the notice, as when there is no transcript. Taking the frozen lines out also re-points a partial compaction's record of the messages it kept. The session starts the CLI itself, so that a reopen and a `close` wait until the CLI before has ended.
> Rejected: leaving a cut conversation to go on from the cut — Claude answers without what came before, and nobody is told; starting over without the notice — chosen against; repairing the cut transcripts — as in hg9g10, the parents they name are gone; waiting by looking for the CLI among the sandbox's processes — the requests that reach the session carry the same session id, so a match is a guess.
> Affects: `../spec/conversation_model.md` (a conversation that starts over) · `../spec/claude_agent_harness.md` (§5, the agent session) · `sandbox/agent-session/chain.mjs` · `sandbox/agent-session/cli-process.mjs` · `sandbox/agent-session/frozen-tools.mjs` · `sandbox/agent-session/session-core.mjs` · `sandbox/agent-session/daemon.mjs` · `server/src/modules/orchestrator/OrchestratorTurnService.ts` · `server/src/modules/orchestrator/OrchestratorSandboxService.ts`
> Relation: partially supersedes [hg9g10](hg9g10-taking-the-frozen-lines-out-keeps-the-transcripts-chain-whole.md) §2.4 (transcripts already cut are not repaired) and §4 (the first two consequences).

## 0. Summary / TL;DR

1. **A cut transcript starts over.** Before a conversation's message resumes it, the app walks its transcript as the
   CLI's loader does. When the walk stops at a parent that is gone, the transcript is removed and the turn takes the
   path of a lost one: the earlier turns are handed over and the conversation is told.
2. **A compaction's kept messages are re-pointed too**, when the frozen lines are taken out.
3. **The session waits for the old CLI** before it rewrites the transcript for a reopen, and before it answers `close`.

## 1. Context

hg9g10 kept new cuts from happening and left the ones already made: 123 of 400 recent transcripts on 2026-11-04. A
conversation with one goes on as a normal resume, because the app decides new or resume only by whether the
transcript is there. So it posts no notice, attaches no earlier turns, and Claude does not know what came before the
cut.

Reading the SDK 0.3.284 bundle on 2026-11-04 showed two more ways in which the transcript loses part of the
conversation:

- **A partial compaction's kept messages.** A compact boundary can carry a record of the messages it kept, either
  `compactMetadata.preservedMessages` (an anchor and an ordered list) or `preservedSegment` (head, anchor and tail).
  The loader splices those messages in before it walks, and skips the whole splice when one of the listed messages is
  missing. hg9g10 re-pointed only `parentUuid` and `logicalParentUuid`. Whether the CLI ever lists a frozen line
  there was not measured: the fix costs nothing when it does not.
- **The old CLI goes on after `close()`.** The SDK's `close()` ends the CLI's input, waits 2 s, sends SIGTERM, and
  sends SIGKILL 5 s later. A reopen rewrote the transcript and started the new CLI at once. A `close` was answered at
  once, and the app removed the transcript next. A line the old CLI wrote meanwhile could be lost, or could bring a
  removed transcript back. Whether it writes then was not measured.

## 2. Decision

1. **A cut transcript is a lost one.** It is cut when the walk back from the conversation's latest leaf stops at a
   parent the file does not hold. The walk is the loader's: the lines it reads, the kept messages spliced in first,
   and the latest leaf that reaches a message (not a subagent's line, not a progress line). A cut that lies only
   before a compact boundary is not one, because the resume never reads past the boundary.
   - The walk runs before a person's message, when no turn and no background work is running (closing the session
     would end them). Each app slot walks a session once, since a whole transcript stays whole after hg9g10. A
     deploy walks each session once more.
   - When it is cut, the session is closed and the transcript is removed, as for a run that starts over. The turn then
     finds no transcript, and the start-over of `conversation_model.md` follows: the earlier turns and the notice.
   - A walk that cannot be read, or that finds no message, counts as whole: a transcript is never taken as lost on a
     guess.
2. **Taking the frozen lines out re-points the kept-message record.**
   - A taken-out uuid leaves the ordered list.
   - An anchor or a tail that names a taken-out line moves to the parent that line leaves. A head moves to its first
     kept descendant in the file's order.
   - One with nowhere to go stays as it is.
3. **The session starts the CLI itself**, through the SDK's `spawnClaudeCodeProcess`, so that it can tell when the CLI
   has ended.
   - A reopen takes the frozen lines out and starts the new CLI only once the one before has ended.
   - `close` is answered only then.
   - There is no wait limit of its own: the SDK's SIGKILL ends the CLI within 7 s.

## 3. Alternatives

- **Leave a cut conversation to go on from the cut** (hg9g10 §2.4). Claude answers without what came before, and
  nobody is told. Chosen against on 2026-11-04.
- **Start over without the notice.** The person would not know why Claude forgot. Chosen against with the above.
- **Repair the cut transcripts.** The parents they name are gone from the file, so the right parent can only be
  guessed (hg9g10 §3).
- **Find the old CLI among the sandbox's processes and wait for it to go.** Every request that reaches the session
  carries the same session id in its arguments, so picking the CLI out of them is a guess. Not chosen.

## 4. Consequences

- A cut transcript is removed for good. The conversation's text stays in the app, but Claude is handed only the
  earlier turns of a start-over, without the tool results and the files it read. The notice is the start-over's own,
  and it names the workspace being cleaned up as the reason, which is not this cause.
- A transcript that the CLI itself left cut, and not through the frozen lines, starts over too. This is once per app
  slot, because the slot does not walk that session again.
- A person's message pays one walk per session per app slot. Its cost on a large transcript was not measured; it runs
  within the sandbox probe's 5 s, and a walk that runs out of time counts as whole.
- A reopen waits for the old CLI to end, and so does a `close`, which is what a start-over sends. How long that takes
  was not measured; the SDK's SIGKILL bounds it at 7 s.
- The SDK put the tail of a failed CLI's stderr into its error only for a CLI it started itself. The session now logs
  that tail, the same 2,048 characters, in its own log when the CLI exits with an error.
- It depends further on the transcript's internal format (the kept-message record) and on the SDK's spawn hook. Both
  come with the SDK, which is pinned by the lockfile (ADR qp0067).

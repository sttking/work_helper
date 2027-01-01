# one3z8. A batch of slot moves lists the old slot once and moves eight sessions at a time — Decision Record

> Date: 2026-11-03
> Affects: `../spec/conversation_model.md` (I17a) · `../spec/claude_agent_harness.md` (I21) · `server/src/modules/claude/ClaudeSlotService.ts` · `server/src/modules/orchestrator/OrchestratorTurnService.ts` · `server/src/modules/orchestrator/ClaudeSlotAutoMoveService.ts` · `server/src/controllers/claude-auth-admin.controller.ts`

## 0. Summary / TL;DR

Moving a session to another slot looks for the session's transcript in the old slot, and every file operation there is
a call to the runner box. The search scanned the old slot's whole `projects/` once per session, so a batch cost
sessions × directories calls. The account screen also asked every session at once. On 2026-11-03 a 439-session move
out of a slot with 468 project directories took tens of seconds where it had taken a few. Now a batch lists each old
slot once, and the account screen moves at most eight sessions at a time.

## 1. Context

- **What it costs.** `carrySession` listed `<slot>/projects/` and, for each directory, checked that it was a directory
  and that `<session>.jsonl` was in it: about two runner calls per directory, per session. The app's server and the
  runner are on different boxes, so each is an HTTP round trip.
- **What happened (2026-11-03 22:52 UTC).** An admin moved 439 sessions from `business` to `kjw` on the account
  screen. `business` held 468 project directories at the time (measured on q-play-sandbox the same night). The request
  asked all 439 at once (`Promise.all`), so roughly 400,000 runner calls were in flight together. The log shows the
  moves trickling at one per second for 14 seconds, then about 430 completing in three. Every one of them found no
  transcript, which is the normal case for a conversation session, whose history is in its own volume (ADR qp0051).
- **Why it had been fast.** The cost is the product of the sessions moved and the old slot's directories. Both had been
  small; 633 sessions had collected on `business` after an automatic move (#1519), so both were large.

## 2. Decision

| # | Item | Decision | Evidence |
|---|---|---|---|
| (1) | The search | A batch lists each old slot's transcripts once, as session id → project directories: one listing of `projects/` and one of each directory in it, eight directories at a time. A move then looks its session up there and touches the slot only to copy what is found. A move outside a batch scans as before, now with one call per directory instead of two | decided 2026-11-03 |
| (2) | What a batch is | One request on the account screen, and one pass of the automatic move (I21). The listing lives as long as the batch and no longer | decided 2026-11-03 |
| (3) | Moves at once | The account screen moves at most **8** sessions at a time. The automatic move already moves one at a time and is unchanged | decided 2026-11-03 |
| (4) | A slot that cannot be listed | The batch falls back to the per-session scan for that slot; a move never fails on the listing | decided 2026-11-03 |

## 3. Alternatives

- **A runner operation that finds a file by name under a directory.** One call per session instead of one listing
  per batch, and no snapshot. It changes the runner's protocol on both boxes; a batch listing needs nothing new.
- **Deriving the project directory from the session's working directory.** The CLI's encoding of a path is not ours to
  copy, and a session can have transcripts under more than one directory.
- **No cap, only the listing.** The listing removes the search's calls, but each move still asks its sandbox for its
  status; hundreds at once still queue behind each other on the runner.

## 4. Consequences

- A transcript written after its slot was listed is not carried by that batch. The sessions a move takes are idle, and
  a conversation session's history is in its volume either way.
- Eight is a guess between hiding the round trip and not flooding the runner; it lives beside the code that uses it.
- The cost of a batch now grows with the sessions plus the directories, not their product.

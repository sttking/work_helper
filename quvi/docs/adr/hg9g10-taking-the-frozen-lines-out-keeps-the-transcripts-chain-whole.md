# hg9g10. Taking the frozen lines out keeps the transcript's chain whole — Decision Record

> ⚠️ **Partially superseded by ADR [n15xh9](n15xh9-a-cut-transcript-starts-over-and-a-reopen-waits-for-the-old-cli.md)** (2026-11-04) — §2.4 and the first two consequences of §4. A transcript already cut is now taken as lost and starts over, and a partial compaction's record of the messages it kept is re-pointed too. Re-pointing an entry past the taken-out lines (§2.1–2.3) stands.

> Date: 2026-11-04
> Decision: When a resume takes the `prompt_snapshot` and `deferred_tools_record` lines out of the transcript (ADR ftz4q8), an entry that named a taken-out line as its parent is pointed at that line's own parent, through any run of taken-out lines. Lines that need no change stay byte for byte. Transcripts already cut are not repaired.
> Rejected: repairing the transcripts already cut — the parents they name are gone from the file, so there is nothing exact to point them at.
> Affects: `../spec/claude_agent_harness.md` (§5, the agent session) · `sandbox/agent-session/frozen-tools.mjs` · `server/src/modules/orchestrator/agent-session.spec.ts` · [#1525](https://github.com/daquv-core/q-play/pull/1525)
> Relation: partially supersedes [ftz4q8](ftz4q8-a-resumed-session-takes-the-prompt-and-tools-it-is-given-now.md) §2.1 (other lines kept as they are).

## 0. Summary / TL;DR

1. **The transcript is a chain.** Each entry names the one before it (`parentUuid`), and a resume rebuilds the
   conversation by walking that chain back from the last message. A frozen line is nearly always the parent of the next
   entry, so taking it out alone cut the chain there: the resumed session saw only what came after it.
2. **A child of a taken-out line now points past it**, at the nearest parent that stays. The same holds for a compact
   boundary's `logicalParentUuid`.
3. **What is already cut stays cut.**

## 1. Context

Conversations lost their earlier context after a redeploy, a slot move, or anything else that reopened the session.
The app did not see it: it found the transcript, logged a normal resume, and only two "대화 기록 없음 — 새로 시작"
restarts were logged in four days.

Measured on q-play-sandbox, 2026-11-04, over the 400 most recent conversation transcripts in the chat volumes,
structure only (no message content read):

- 2,747 of 2,749 frozen lines were another entry's parent.
- In 123 of the 400, walking back from the last message stopped at a missing parent; the other 277 reached their root.
- 68 transcripts of ten or more messages lost more than half of them (e.g. 113 of 3,345 reachable, 63 of 2,480).

The SDK 0.3.284 bundle's transcript loader, read 2026-11-04, walks back from the leaf by `parentUuid` and stops at the
first parent it does not find. It does not follow `logicalParentUuid`.

## 2. Decision

1. **Every resume still takes the same lines out** (ADR ftz4q8 §2.1).
2. **An entry whose `parentUuid` or `logicalParentUuid` names a taken-out line is pointed at that line's own parent**,
   followed through any run of taken-out lines (a snapshot is often followed by a tool record). A run that ends at no
   parent leaves the entry a root.
3. **Lines that need no change are left byte for byte.**
4. **Transcripts already cut are not repaired.**

## 3. Alternatives

- **Repair the transcripts already cut.** The uuids they name are no longer in the file, so the right parent can only
  be guessed. Not chosen.

## 4. Consequences

- A conversation whose transcript was cut before this goes on from the cut. The app decides new or resume only by
  whether the transcript is there, so it treats such a conversation as a normal resume: it does not post the
  start-over notice, and it does not attach the earlier turns.
- Only `parentUuid` and `logicalParentUuid` are re-pointed. A partial compaction's record of the messages it kept
  (`compactMetadata.preservedMessages` / `preservedSegment`) is not. The loader skips the whole splice when one of the
  kept messages is missing, so a frozen line in that record would drop the kept messages from a resume. Whether the
  CLI ever lists a frozen line there was not measured.
- The fix ships in the agent sandbox image. A conversation picks it up when its sandbox is next created on that image.

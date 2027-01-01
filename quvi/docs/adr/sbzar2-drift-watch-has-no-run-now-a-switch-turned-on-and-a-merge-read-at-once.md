# sbzar2. Drift Watch has no Run now — a switch turned on and a merge read at once — Decision Record

> Date: 2026-12-05
> Decision: Drift Watch has no Run now, on the Drift tab or on QuviBot. Turning a switch on (the Universe's, or a DB
>   Source's it had left out) reads at once. A fix closes its flags by a re-judge against main that only closes:
>   import-from-db re-judges the tables it has just read, and a merge into main re-reads the flagged semantic tables it
>   changed and judges them against the merged main; a flagged semantic table the merge removed closes unread. A revert,
>   which also makes a new main, re-reads the same way.
> Rejected: a `run` argument on `GetSettings` — a read is loaded for Auditors and unattended turns, which would then hit
>   customer DBs and write flags, and one read cannot raise a vanished table or column anyway (two reads in a row,
>   SL-I67); closing at import against the Branch — import writes on a Branch, so the flag would leave the list while
>   main, what the agent reads, still diverges, and an abandoned Branch would bring it back only after the next reads
>   (two of them for a vanished table or column), the shape Ignore was removed for (ADR
>   [wrtcjw](wrtcjw-a-drift-closes-only-by-a-fix-and-a-comment-change-is-adopted-or-kept.md)); re-judging at import
>   against main only — the fix reaches main by merge, so the fixed flag would stay open until the next period, the gap
>   Run now used to fill.
> 영향 도메인: semantic_layer · ui_ux · quvibot
> 관계: partially supersedes ADR [wrtcjw](wrtcjw-a-drift-closes-only-by-a-fix-and-a-comment-change-is-adopted-or-kept.md) §2 ("`EditSettings` area `driftWatch` has only op `run`"; "the next read closes the flag").

## 1. Context

Run now read every DB Source of a Universe on demand (#9225). A person pressed it at two moments: right after turning
Drift Watch on, since the first read otherwise waited up to an hour for a tick, or a period for a Universe turned back on;
and after merging a fix, since the flag otherwise stayed open until the next period.

## 2. Decision

- **No Run now**: the Drift tab's button, `POST /semantic-layer/drift/run` and QuviBot's `EditSettings` area
  `driftWatch` op `run` are removed.
- **A switch turned on reads at once**, after the save commits. If another run holds the lock, the next tick reads a
  Universe not read since a switch was turned on, whatever its period.
- **A re-judge closes what a fix fixed**: the same comparison against main for some semantic tables, which closes what it
  no longer sees, raises nothing, adds no read in a row and leaves the last read as it was. Import-from-db re-judges with
  what it read, so it closes only what the DB itself took back. A merge into main re-reads only the flagged semantic
  tables whose table, columns, their visibility or source comment record it changed; a revert re-reads the same way,
  since it too puts definitions on main that the flags were judged without.

## 3. Why

Both moments a person pressed Run now for are moments quvi already knows about, so quvi reads then. Reading only what a
merge changed and still carries a flag keeps the DB load proportional to a person's merge. A re-judge that could raise
or count reads would let imports and merges, not the schedule, decide how often a DB is read.

## 4. Consequences

- **`semantic_layer.md`** — SL-I67 states how a run starts and what a re-judge is; SL-I68 drops Run now from the
  operator's writes and lets a re-judge close a flag; SL-C13 drops running a read now.
- **`ui_ux.md`** — UX-A12 drops Run now.
- **`quvibot.md`** — BOT-C30 drops Drift Watch's read now from the confirmation cards.

## Appendix

### Changelog
- **2026-12-05** — Written.

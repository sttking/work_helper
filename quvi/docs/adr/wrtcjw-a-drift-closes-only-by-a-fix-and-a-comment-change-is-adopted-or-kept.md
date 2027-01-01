# wrtcjw. A Drift closes only by a fix, and a comment change is adopted or kept — Decision Record

⚠️ **Partially superseded by ADR [sbzar2](sbzar2-drift-watch-has-no-run-now-a-switch-turned-on-and-a-merge-read-at-once.md)** (2026-12-05) — §2 "`EditSettings` area `driftWatch` has only op `run`" and "the next read closes the flag": Run now is removed, and a merge into main re-reads the flagged semantic tables it changed so the fix closes the flag at once. The rest — no Ignore, adopt or keep — stands.

> Date: 2026-12-05
> Decision: Drift Watch has no Ignore. A flag closes only when a read no longer sees it on main. A `COMMENT_CHANGED` is
>   decided one of two ways, both import-from-db of that semantic table on a Branch: adopt (the description also takes
>   the new comment) or keep (import alone — the source comment record moves, the description stays). Flags ignored
>   before this are open again.
> Rejected: keeping Ignore for `COMMENT_CHANGED` only — it is the one kind keep covers, and keep closes the flag instead
>   of hiding it; a separate "keep" operation that writes the source comment record at once — the record is on the
>   version axis and import alone writes it (SL-I63), so a second writer would bypass the merge review that is the
>   second place to see "the comment changed, the description did not"; dropping the ignored flags and waiting for the
>   next read to raise them — they would come back anyway (a gone table or column only after two reads), so dropping
>   only adds periods during which an open divergence is missing from the list.
> 영향 도메인: semantic_layer · ui_ux · quvibot
> 관계: partially supersedes ADR [techch](techch-drift-watch-flags-source-db-drift-on-a-schedule-a-universe-turns-on.md) §2 ("an operator can ignore one").

## 1. Context

ADR techch let an operator ignore a flag, with no reason recorded. Ignore hid a real divergence from the open list
instead of resolving it (#9225). For `TABLE_GONE` and `COLUMN_GONE` it left the agent reading something the DB no
longer has, while the false positives it might have served are already held back: a failed read judges nothing, and a
vanished table or column needs two reads in a row (SL-I67). `COMMENT_CHANGED` was the one case it served: the DB
comment changed, and the operator wants the description as it is. The flag closes only when the source comment record
(SL-I63) matches the DB, so Ignore was the only way to close it without adopting the comment.

## 2. Decision

- **No Ignore** on the Drift tab or on QuviBot (`EditSettings` area `driftWatch` has only op `run`). The `IGNORED`
  status is gone; the tab lists open and resolved flags.
- **A comment change is decided**, adopt or keep, on a Branch, by import-from-db of that semantic table. Import already
  moves only the source comment record and never the description (SL-I63), so keep needs no new operation. Adopt is
  the same import plus a description edit. Either reaches main by merge, and the next read closes the flag. It raises
  again only if the DB comment changes again.
- **Deployed ignores**: the ignore lived in its own store field beside the flags, which stayed `OPEN`. A startup
  correction deletes that field once, so the flags show as open again.

## 3. Why

A list that can be told to look away stops meaning what it says. Every kind now has a fix that closes it: a column
re-import deprecates (SL-I11), a table is deleted or repointed on a Branch (SL-I64), a comment is adopted or kept.
Keeping keep on import keeps one writer of the source comment record and puts the decision in the merge diff, where
past main versions already serve as the comment history.

## 4. Consequences

- **`semantic_layer.md`** — SL-I67 drops the ignore bullet; SL-I68 states how a flag closes and the two decisions for a
  comment change, and drops ignoring from the operator's writes; SL-C13 drops the ignored status and the Ignore write.
- **`ui_ux.md`** — UX-A12 drops Ignore.
- **`quvibot.md`** — BOT-C30 and BOT-C43 drop ignore from the Drift Watch cards and the button examples.

## Appendix

### Changelog
- **2026-12-05** — Written.

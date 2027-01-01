# techch. Drift Watch flags source DB drift on a schedule a Universe turns on — Decision Record

⚠️ **Partially superseded by ADR [wrtcjw](wrtcjw-a-drift-closes-only-by-a-fix-and-a-comment-change-is-adopted-or-kept.md)** (2026-12-05) — §2 "an operator can ignore one, and an ignored flag stays ignored until the DB shows the thing again": Ignore is removed; a flag closes only by a fix, and a comment change is adopted or kept by import-from-db on a Branch. The rest — the schedule, what is flagged, two reads in a row, flag-only — stands.

> Date: 2026-11-06
> Decision: a Universe may turn on Drift Watch: on a deployment-wide schedule quvi reads each DB Source the Universe binds
>   and lists, against main, the tables and columns the Semantic Layer points at but the DB no longer shows, and the DB
>   comments that changed since import recorded them. It only flags; deprecation stays import-from-db's. Off by default.
>   The switch, the reads and the list live on the Semantic Layer screen's Drift tab.
> Rejected: demoting elements on the schedule (SL-I11's cascade run by a timer) — "not visible" is not "deleted" (revoked
>   permission, another schema, a rename), and a timer would cascade-delete Expressions and Joins on a false positive with
>   nobody looking; one deployment-wide switch — Universes differ in how close to the DB their definitions must stay, and a
>   source too loaded to read at night could not be left out; a switch on the Settings or DB Source screen — the person who
>   turns it on comes straight back to see what it found and whether the read worked, and a DB Source can sit in several
>   Universes, so its screen cannot tell which Semantic Layer to compare with; a new agent tool for the switch — reading a
>   customer DB on a schedule is a decision a person answers for (UX-I6 row 1)
> 영향 도메인: semantic_layer · ui_ux · ui_glossary
> 관계: changes SL-I11's "quvi never detects drift on its own"; SL-I64's banner keeps its judgment and gains a second place.

## 1. Context

SL-I11 made import-from-db the only drift trigger: no cron, no re-run introspection. SL-I64 flagged vanished tables only in
step 1 of the import dialog. Until an operator reran import, a definition pointing at a dropped column or table, or a
description written against a DB comment that has since changed, went on being loaded into every question the agent
answered, and nobody was told. How close a Universe's definitions must stay to the DB differs per deployment, so the issue
(#2895) asked for detection as an option.

## 2. Decision

- **Drift Watch**, per Universe, off by default. Within a Universe that turned it on, each DB Source it binds can be left
  out. The period is one value for the deployment, like the Document refresh (DOC-C6); runs across instances share the
  scheduler lock, and an operator can run it at once.
- **What it flags**: a model whose table the DB no longer shows, an INCLUDED or EXCLUDED element whose column the DB no
  longer shows, and a recorded source comment (SL-I63) that differs from the DB's current comment. The comparison is
  against main, the definitions the agent reads.
- **False positives are held back**: a failed read judges nothing; models outside the schema or catalog the read covered
  are not judged (SL-I64's narrowing); a vanished table or column is listed only after two reads in a row miss it. A
  comment change needs no second read, because a read that returns a comment has seen the column.
- **It only flags.** Nothing in the Semantic Layer changes. An operator fixes on a Branch, or hands the list to QuviBot,
  which fixes on a Branch with the tools it already has. A flag that later reads present again is resolved on its own; an
  operator can ignore one, and an ignored flag stays ignored until the DB shows the thing again.
- **Where**: the Semantic Layer screen gets a Drift tab, with an address, out of the Version axis like the Document tab:
  the switch, the last read per DB Source, and the list.

## 3. Why

SL-I11's worry was an automatic trigger changing state nobody asked to change. Flagging changes no state, so it keeps the
worry and drops the blindness. Demotion stays where a person asked for it: import-from-db, or a Branch someone merges.
Two reads in a row is the cheapest guard against a night when a permission was briefly revoked; it delays a true drift by
one period, which a schedule measured in hours can afford.

The tab follows the precedent of Prospector's Settings tab and Anomaly Watch's floor (UX-A9, UX-A10): a feature's switch
sits beside what it produces, because turning it on and reading what it found are one job (UX-I12), and a notice or a
QuviBot draft needs an address to point at (UX-I14 row 3).

## 4. Consequences

- **`semantic_layer.md`** — SL-I11 names Drift Watch as the second detector and keeps deprecation import-only; SL-I64 notes
  Drift Watch flags vanished tables too; SL-I67 (what Drift Watch flags and when), SL-I68 (it changes nothing) and SL-C13
  (the Drift tab) are added.
- **`ui_ux.md`** — UX-A12: Drift Watch's switch sits on the Drift tab.
- **`ui_glossary.md`** — `Drift` is a product term.

## Appendix

### Changelog
- **2026-11-06** — Written.

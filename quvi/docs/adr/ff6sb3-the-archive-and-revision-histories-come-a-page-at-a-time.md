# ff6sb3. 문서 아카이브, the revision histories and the decided proposals come a page at a time — Decision Record

> ⚠️ **Partially superseded** (2026-11-14) — the 문서 아카이브 list: its screen and its list route are removed; docmill's runs are paged on the 문서 list (`../spec/business_document_ledger.md`). The other lists stand.
> Date: 2026-10-01
> Affects: `../spec/docmill_integration.md` (I25) · `../spec/pr_gateway.md` (§5 line-divergence ledger) · `../spec/quvi_link.md` (§5 manual screen) · `server/src/common/page.ts` · `server/src/controllers/{docmill-archive-list,gateway-rules,docs,quvi-link-console}.controller.ts` · `server/src/db/repositories/{DocmillArchive,VersionDiffRevision,RubricRevision,BackportRulesRevision,RubricProposal,QuviDocRevision}Repository.ts` · `web/src/lib/more.tsx` · `web/src/{archive/Archive,versiondiff/VersionDiff,docs/Docs,quvilink/QuviLink}.tsx`
> Partly superseded 2026-11-10: the backport rules' history and the decided criteria proposals no longer exist as lists; of the revision histories only the rubric's pages (on `rubric/page`).

## 0. Summary / TL;DR

Four console screens read lists that only grow. Each now gives the newest page and a cursor, and a "더 보기" at the
list's end reads the next page from it:

- **문서 아카이브** — 50 runs (cards) a page. The filters are in the query, so they reach the whole archive, and the
  customer choices are every customer in it.
- **분기 대장** — each of the three histories (대장 · 검수 기준 · 백포트 규칙) 20 revisions a page, read without the
  document bodies it never showed. 처리된 제안 50 a page, decided ones only.
- **설명서 / quvi 연결** — each doc's history 20 revisions a page, without bodies. Every doc's current text is one
  read, every doc's first history page another, where they were read doc by doc (and link by link).

## 1. Context

- **The archive read the newest 200 files and filtered inside them.** A document older than that was not on the
  screen under any filter, and a customer only older documents had was not among the choices — the filter could not
  even be asked for it. The cap was the Java's, carried across in the port (2026-10-01, in chat: stop unbounded reads and
  page the console's lists).
- **The histories read every revision with its whole body.** A 분기 대장, 기준 or 설명서 revision is the whole
  document (a 설명서 up to 60,000 characters); the screen draws a one-line summary of each. The read grew with every
  merge (the ledger takes a revision per merge), every proposal applied and every save.
- **"처리된 제안 — 최근 50건" was the newest 50 proposals, pending ones included,** filtered on the screen; so it
  showed fewer than 50 and nothing older.

## 2. Decision

| Decision | Value | Evidence | Basis |
|---|---|---|---|
| (1) The archive's page | 50 runs | arbitrary | A run (one card) is the unit a person reads; paging files would split a card across pages |
| (2) The archive's order | A run's latest file time, then its largest id | — | A cursor needs a total order; the largest id is one run's alone |
| (3) The archive's filters | In the query, over every row; a run's files are those that pass the filter, as before | — | Filtering inside a page hides what is older than the page |
| (4) The archive's customer choices | Every customer in the archive, whatever is filtered | — | As before: a choice must not hide the way back |
| (5) The archive's count | "문서 N회차" is every run the filter passes, not the runs read | — | The heading would otherwise drop as pages are not read |
| (6) A revision history's page | 20, without bodies | arbitrary | The screen shows summaries; the current body comes with the current revision |
| (7) 처리된 제안's page | 50, decided ones only, newest first | arbitrary (the old "최근 50건") | Pending ones have their own box |
| (8) Cursors | A history: the last revision shown (`before=<n>`, read below it). The archive and the proposals: `<epoch ms>:<id>` of the last row, compared at millisecond precision | — | Rows are appended above the cursor and arrive on the next re-read, not twice. Times are stored to the microsecond; comparing at the cursor's precision keeps a row from coming again at a page boundary |
| (9) A bad cursor | 400 | — | Answering the first page again would make the screen append it twice |
| (10) The next pages' reads | The archive: its data read with `before`. 분기 대장: one read for its four lists (`list=`), open to everyone who may read the screen. 설명서: `GET /docs/history` (the person's own with `mine=true`, else shared). quvi 연결: `GET doc/history` (admin) | — | 분기 대장's next pages are the rest of the model every signed-in person may read |
| (11) After a write | The screen re-reads, and every list starts over from its first page | — | A revision number, a history and a proposal's state are the server's answers |

## 3. Alternatives

- **Raising the archive's 200.** It moves the edge, and every screen load reads more files to show the same first
  cards.
- **Offset paging.** A run that gains a turn moves to the top of the archive, and a proposal decided while the list is
  open enters it in the middle: an offset then repeats or skips rows. A keyset cursor does neither for rows that did not
  move.
- **Scrolling that reads on by itself, as the chat's thread list does (pj6dmj).** These are lists one reads to find
  something in, inside cards and sheets with no scroll container of their own; a button is enough.
- **Paging the history's first page per doc with one read each.** The person's and the admin's 설명서 screens list
  every doc with its history; one windowed read gives every doc's first page at once.

## 4. Consequences

- **An archive run that gains a turn while the list is open moves to the top, which has been read already;** it shows
  there on the next read. Its older position does not appear twice.
- **The archive's page reads count every run the filter passes,** and the customer choices read every distinct
  customer, on each page — two reads that are cheap next to reading 200 files.
- **The backport rules proposals' "recent 50" read is left as it was** — no screen reads it.
- **An older screen that does not know the cursors still gets the first pages,** and `처리된 제안` no longer carries
  pending proposals.

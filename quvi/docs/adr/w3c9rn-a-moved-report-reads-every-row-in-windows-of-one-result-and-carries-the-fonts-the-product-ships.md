# w3c9rn. A moved report reads every row in windows of one result, speaks the console's language and carries the fonts the product ships

> Date: 2026-12-19
> Decision: A dataset over one call's rows is read in full by windows (`offset`) through `CallDataEndpoint`, joined by the compatibility layer only while every window carries the same `resultId`; a call reaches the first 10,000 rows of a result and a larger one is an error. The owner's windows are cut from the kept result; any other window re-runs the SQL and carries a keyed signature of the whole result. The chart kit's language is the console's, put in the frame's address. Fonts the product ships under the SIL Open Font License are served by the host to every app; a font it does not ship is said on the report's result line.
> Rejected: A held result per reader — rows stored per viewer with an expiry is a table of its own, for a read over in seconds. Re-running per page unsigned — the data and the order of an unordered statement can move between pages and the app would draw a total that is silently short. Windows over the kept result only — a shared viewer and every read with values would still stop at 1,000 rows. Font files in the bundle — a bundle holds text only. The kit waiting for the host's answer to initialize — the document's scripts run, and the kit reads its words, before it can arrive.
> 영향 도메인: `quvi_app.md` (QAP-C14, QAP-C3), `mcp_server_forward.md` (MSF-IR1)

## 1. Context

The report screen read every page of a dataset (`ReportDataStorageService` pages of up to 16,000 rows, joined by the parent). `CallDataEndpoint` returned at most 1,000 rows, so the compatibility layer of a moved report answered a larger dataset with an error and the table showed nothing. CTO 2026-12-19: the data surface gains paging and the kit reads every row; the kit follows the console's language; fonts go with the app when the license allows.

## 2. Decision

- `CallDataEndpoint` takes `offset` (0–9,999) beside `limit`; `rowCount` stays the result's total and `truncated` says rows follow. Naming `offset` adds `offset` and `resultId` to the answer. A call reaches 10,000 rows (ten calls of the call maximum).
- For the owner's kept result the kept rows grow to 10,000 and a window is cut from them, running nothing; `resultId` is when they were kept. For anyone else and for reads with values each window re-runs the SQL and keeps its own rows; `resultId` is an HMAC (key derived from the deployment's signing key) over every raw row in order, so a changed row or a changed order changes it. Statements are never rewritten, so no `ORDER BY` is added; an unordered statement that disagrees with itself fails the read.
- The compatibility layer joins windows while `resultId` and `rowCount` agree, reads again up to three times, then fails naming the dataset and `ORDER BY`. A result over 10,000 rows fails after the first window naming its row count. Never part of the rows.
- The host puts `lang` (`ko`/`en`) in the frame's address beside the nonce; the layer sets the kit's words from it before any script runs.
- Pretendard and JetBrains Mono (OFL 1.1, already shipped for the console) are served with their license texts at `<bundle>/_fonts/`; `_kit/report-fonts.css` declares them, and a moved report whose CSS names one gets the link. A named font that is neither shipped, a generic name nor a font every system has is a "left out" line.

## 3. Why

Windows over a result that cannot move under the reader keep the data surface general (any MCP client pages the same way) and need no new storage or changeset. The signature turns the one thing a re-run cannot promise into a failure the person can read. The ceiling bounds both the app's page and the cost of ten full runs. A font file is binary and the bundle store is text only (DL-I7, DL-I14), while `font-src 'self'` allows only the app's own address; the host's `_fonts/` path meets both without a second copy of the files in every bundle.

## 4. Consequences

- **`mcp_server_forward.md`** — MSF-IR1 gains the windows, the ceiling, the signature and their cost; the kept result holds up to 10,000 rows.
- **`quvi_app.md`** — QAP-C14 reads every row of a dataset, follows the console's language and carries the shipped fonts; the two open questions on paging and language close, and one on deployment-installed fonts opens.

## Appendix

### Changelog
- **2026-12-19** — Written.

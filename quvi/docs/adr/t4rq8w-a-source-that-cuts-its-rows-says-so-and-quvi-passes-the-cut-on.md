# t4rq8w. A source that cuts its rows says so, and quvi passes the cut on — Decision Record

> Date: 2026-11-15
> Decision: a PROXY gateway that returns only a result's leading rows marks the response `meta.truncated: true`. quvi
> does not page the source to the end: the item carries the rows received, `rowCount` is their count, and `hasMore`
> tells the caller more follow; later rows come through the row path one page at a time, each a reread with the
> dialect's page clause.
> Rejected: quvi pages the source to the end to count every row — undoes the source's policy and calls it once per page
> before the first answer; an option choosing between the two per request or per DB Source — no case needs it yet, and a
> caller-side switch was removed once already (ADR 0173); a row limit field in the request or the response — the page
> clause already carries the range, and a source cut by bytes has no row count to report.
> 영향 도메인: proxy · nl2sql_runtime · mcp_server_forward

## 1. Context

Some gateways in front of a customer's database return at most a fixed number of rows per call, by their own policy.
The PROXY wire had no way to say so (PX-C10 promised the whole result), so quvi took the cut rows as the whole result:
`rowCount` was the gateway's limit, no error appeared, and because quvi believed it had every row it never asked for
more — the page clause that rereads later ranges (NR-I17) was never reached.

Databases themselves do not cut and mark: they return everything or fail (PostgreSQL's `statement_timeout`, BigQuery's
byte limits), or cut silently through account settings quvi cannot see. Cut-and-mark is an API-layer behaviour — the
Databricks SQL Statement Execution API marks a cut by `row_limit` or `byte_limit` in `manifest.truncated` — so the
contract belongs on the gateway wire, not on any dialect.

## 2. Decision

1. **Wire.** `meta.truncated: true` on a `/sql` response with at least one row means the rows are the leading rows and
   more follow (PX-C14). Absent or false means whole, so every deployed gateway stays compliant. The request does not
   change; how the gateway decides, and whether its limit counts rows or bytes, is its own.
2. **No paging to the end.** The item keeps the received rows as its window and is **more**: `result.hasMore: true`,
   `rowCount` = rows received, always lazy so the caller has the row path (NR-C17). Execution of every other result
   still reads to the end and counts (NR-I5).
3. **Pages.** A page past the received rows is a reread with the page clause (NR-I17); whether that reread was cut — at
   the page end or by the source — is the page's `hasMore`. Callers advance `offset` by the rows a page carried, since a
   cut page can be shorter than `limit`.
4. **Agents.** The SQL agent's tool response and the MCP data surface (`AskData`, `GetResultPage`) say the same in words
   as well as `hasMore`, so a model does not total the received rows as the whole.

## 3. Why

Paging around a cut to fill in the count would make quvi do what the source owner chose not to allow, and would call the
source once per page before the first answer (thousands of calls for a large result behind a small limit). Saying
"more" keeps what NR-I5 guards — never presenting values counted from cut rows as the whole — without that cost: every
row stays reachable one page at a time. The price is the total row count, which the caller no longer knows up front.

An option would let a deployment choose paging to the end, but no deployment has asked for it; it can be added later as
a DB Source setting if one does, whereas removing an option is hard.

## 4. Consequences

- **`proxy.md`** — PX-C14 (new): the mark and how quvi reads it. PX-C3 lists `truncated` among the `meta` keys quvi
  reads; PX-C10's response may be the leading rows.
- **`nl2sql_runtime.md`** — NR-I5: the cut result is the one result not read to the end; callers advance by rows
  received. NR-C17: `result.hasMore` and the page's `hasMore`; a cut item is always lazy. NR-I17: the window of a cut
  item is the rows received. Vocabulary gains the state **more**.
- **`mcp_server_forward.md`** — MSF-DC2: `AskData` items carry `hasMore`; `GetResultPage` returns it and tells the
  caller how to advance.

## Appendix

### Changelog
- **2026-11-15** — Written.

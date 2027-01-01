# kbamkg. A write saved as a Data Endpoint is approved when it is made and confirmed on each call — Decision Record

⚠️ **Partially superseded by ADR [knwbbb](knwbbb-a-saved-write-is-approved-once-when-made-and-each-call-runs-unasked.md)** (2026-12-17) — §2 point 2 and the report screen's confirmation: a call of an approved saved write runs unasked, as the caller, on MCP, in the chat and on the report screen. Still in force: approval with the Query Breakdown when made (§2 point 1), the rows-changed cap (§2 point 3), a report calling only what its document embeds, and the parameter types (§2 point 5).

⚠️ **Partially superseded by ADR [vaaem8](vaaem8-a-data-endpoint-runs-as-whoever-calls-it-and-its-owner-may-share-it.md)** (2026-12-11) — §2 point 4: a write endpoint is called by whoever it is shared to, each as themselves, and confirmed by them; a report still calls only the endpoints its document embeds.

> Date: 2026-12-10
> Decision: A Data Endpoint may hold a statement that is not read-only. Making it asks a person with the write's Query
>   Breakdown, as SX-C6 asks; until approved it does not run. Each call asks again, lightly — the endpoint, the values
>   and the DB Source's row cap — through the caller's own way to ask: form elicitation on MCP, a confirmation card in
>   QuviBot and in chat, a confirmation the parent page draws on the report screen. No person to ask, no run. A write's
>   rows changed are held to the DB Source's result row cap and roll back over it, for every approved write. A report
>   calls only the endpoints its document embeds, and the first step lets only the endpoint's owner call a write.
>   Data Endpoint parameters gain INTEGER and STRING, and an endpoint may also be listed as a tool of its own.
> Rejected: a Permit that lets a saved write run unasked — the person who knows the intent would no longer stand before a
>   write, and no customer has asked for unattended writes; asking each call with the full Query Breakdown — the statement
>   was reviewed when it was made, and only the values change; a separate number for rows changed — one number per DB
>   Source keeps every door to it on the same answer, and a second one can be split off when a customer asks.
> 영향 도메인: sql_execution · db_connection · mcp_server_forward · report · audit_log · ui_glossary

> ⚠️ This record partially supersedes ADR [ettnq4](ettnq4-a-statement-that-is-not-read-only-runs-once-a-person-approves-it.md): "every write is asked with its Query Breakdown, and no approval carries to another statement" now reads "a saved write is approved with its Query Breakdown when it is made, and each run is still confirmed".

## 1. Context

README (#9859) sets the direction: apps whose SQL changes faster than it is reviewed reach the DB through quvi instead of
holding an account, and the Data Endpoint is their shape. An app needs writes, but ADR ettnq4 asked each write with its
Query Breakdown and kept no approval, so an app's button would show a review screen on every click.

The chat had no way to ask a person at all: the Orchestrator's data-surface client offers no elicitation, so a write
there ended unrun while the Audit Log said it had been asked. And an approved write had no bound on the rows it changed.

## 2. Decision

1. **Approve the statement when it is made.** Making a write endpoint runs the same recognition and refusals as SX-C6
   rows 1–4, shows the Query Breakdown, SQL_BRIEF and scale, and runs nothing; it waits as pending and is removed if no
   one approves it in time.
2. **Confirm each call.** A call re-judges the statement (writes on, no fenced table, one source) and asks to run it with
   these values, through the caller's own way to ask. The chat gains a confirmation card; ExecuteSql writes from the chat
   use it too.
3. **Bound the rows changed.** Every approved write sums the rows its statements changed and rolls back over the DB
   Source's result row cap (DB-C12).
4. **Narrow the callers.** A report calls only the endpoints its document embeds; a write endpoint is called by its owner
   only, as that person.
5. **Values that apps need.** INTEGER (bounded) and STRING (bounded length, the characters already refused stay refused)
   join the parameter types, for reads and writes.

## 3. Why

The review that matters is of the statement; once it is reviewed, what changes per call is the values, and a person
still stands before each run. Keeping "no person, no run" leaves ettnq4's fail-closed whole. The row cap set for a
database's security requirement now answers writes too, as it answers every other door.

## 4. Consequences

- **`sql_execution.md`** — SX-C6 for saved writes and the chat card; the rows-changed cap.
- **`db_connection.md`** — DB-C12 bounds rows changed.
- **`mcp_server_forward.md`** — write endpoints, endpoint tools, parameter types.
- **`report.md`** — calls from a report, values from the screen.
- **`audit_log.md`** — which endpoint and who approved it.

## Appendix

### Changelog
- **2026-12-10** — Written.

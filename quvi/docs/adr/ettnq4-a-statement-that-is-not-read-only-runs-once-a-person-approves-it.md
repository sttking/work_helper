# ettnq4. A statement that is not read-only runs once a person approves it, on a DB Source that allows writes — Decision Record

> ⚠️ **Partially superseded by ADR [6690dj](6690dj-a-write-on-a-table-with-a-row-rule-stays-within-the-rule.md)** (2026-12-29) — a plain write on a table with a `where` rule runs held to the person's rows on PostgreSQL (the "no table it touches has an Access Rule" part). The rest stands: `relation` and unconditional `column` rules, Masking and encryption refuse the write.

> ⚠️ **Partially superseded by ADR [kbamkg](kbamkg-a-write-saved-as-a-data-endpoint-is-approved-when-made-and-confirmed-on-each-call.md)** (2026-12-10) — a write saved as a Data Endpoint is approved with its Query Breakdown when made and confirmed on each call (§2 points 2 and 4 for saved writes), the chat asks through a confirmation card, and approved writes are held to the DB Source's result row cap. Still in force: one tool split by read-only, fail closed, one switch per DB Source, fenced tables refused, one DB Source and one transaction, the account as the boundary.

> ⚠️ **Partially superseded by ADR [dsbj02](dsbj02-a-write-resolves-semantic-layer-names-like-a-query.md)** (2026-12-06) — a write now resolves Semantic Layer names (the "resolving Semantic Layer names in a write" rejection and the "physical names only" part of §2 point 7). The rest stands: one DB Source, one transaction, approval per statement, fenced tables refused.

> Date: 2026-12-06
> Decision: ExecuteSql stays one tool. A read-only statement runs as before. Any other statement (a write, a definition,
>   a permission change, a SELECT with a side effect, several statements, one that cannot be parsed) runs only when its
>   DB Source has writes on, the person approves it after seeing its Query
>   Breakdown, and no table it touches has an Access Rule, Masking or encryption. When no person can be asked, it does
>   not run. The connection account's grants, not quvi's judgment, are the boundary.
> Rejected: a separate write tool — the agent would pick the tool, and "read-only" would again be a name, not a check;
>   refusing whatever is not read-only behind an operator switch (what most database MCP servers do) — the switch opens
>   every write at once and asks no one; running unasked when the client cannot ask (fail-open) — the one surveyed server
>   that asks per statement does this, so the approval is only as good as the client; two warning levels (ask / ask
>   with a strong warning and a check box) — the level would be computed from the same facts the Query Breakdown already
>   shows, and with every statement asked, a second level adds a step, not information; remembering an approval ("do not
>   ask again") — each statement differs, and the record of decisions is what a later rule would be built from; Access
>   Rules checked only when writes are turned on — a rule added afterwards would go unseen; resolving Semantic Layer names
>   in a write — a definition names tables the Semantic Layer does not have, and a write needs the exact physical
>   target; judging an approved statement with Query Guard — a definition has no plan to judge, and the person who
>   approved it has seen its scale; a setting per caller, on the DB Source or on a node — fail-closed
>   already keeps out every caller that cannot ask, and a node's setting lives in a Universe's Version, from which a
>   Universe could open writes on a DB Source other Universes share.
> 영향 도메인: sql_execution · query_breakdown · db_connection · mcp_server_forward · quvibot · audit_log ·
>   query_guard_and_predict_timeout · pipeline

## 1. Context

ExecuteSql ran one read-only statement and refused everything else. Work that has to create a table, change a schema
or load rows could not go through quvi at all, so it went around quvi, past identity, the Audit Log and the result caps.
The pieces needed to do it inside quvi were already there: the read-only judgment (SX-C3, SX-C5), the Query Breakdown,
and two ways to ask a person — the confirmation card (BOT-C30) and the MCP client's form elicitation (MSF-C8).

The survey of other database MCP servers (2026-12-06, from their documentation) found that most open writes with an
operator switch and refuse the rest; only one asks a person per statement, and it runs the statement unasked when the
client cannot ask. Several tools described as read-only were found to run writes.

## 2. Decision

1. **One tool, split by "read-only", not by "SELECT".** A SELECT with a side effect (`nextval`, an advisory lock, a server
   file read) is not read-only. The judgment that already refused these now sends them to a person instead.
2. **Two outcomes: run, or ask.** There is no refusal by statement kind and no warning level. What would have raised a
   stronger warning — an effect outside the DB, a permission change, a part the breakdown cannot explain — is a fact
   in the Query Breakdown, shown first.
3. **The person sees facts, and a summary that only restates them.** The Query Breakdown grows to write statements:
   action, target, conditions, values set, an estimate of scale from the engine's plan, effects outside the DB, and the
   parts it could not explain as raw entries. A new UTILITY node, SQL_BRIEF, restates those facts in a sentence or two;
   where they disagree, the facts win, and without the node the facts are asked alone.
4. **Fail closed.** A caller that cannot ask (the query agent of a person's chat, a client without form elicitation, a
   turn with no screen) does not run it. So writes run from QuviBot (a confirmation card) and the MCP data surface
   (form elicitation).
5. **One switch per DB Source, off by default.** A System Admin turns writes on for a DB Source. The switch names no
   caller: point 4 already keeps out every caller that cannot ask.
6. **Writes stay out of fenced data.** A statement touching — reading or writing — a table with an Access Rule, Masking or
   encryption is refused, checked at every execution. Shaping assumes a SELECT, so a write would delete rows its person
   cannot see, or copy them into a table no rule fences.
7. **Physical names only, one DB Source, one transaction.** A write is not Semantic SQL, is never split across sources,
   and several approved statements commit or roll back together.
8. **The approval is the clearance.** Query Guard does not judge an approved statement (YJ-Q029); the execution time cap
   still bounds it.
9. **The account is the boundary.** quvi's judgment can be wrong; the DB Source account's grants, its time and
   connection limits, and revoked functions are what hold on the day it is.

## 3. Why

Asking per statement keeps the person who knows the intent in front of each write, without a switch that opens every
write at once. Failing closed makes the approval mean something: an approval that disappears when the client lacks a
feature is a convention, not a control. One level of asking, with the facts that matter shown first, keeps the decision
on the statement rather than on a label quvi computed from it. Refusing fenced tables outright is narrower than shaping
writes, but shaping a write is a different problem from shaping a read, and the first DB Sources to turn writes on hold
no fenced data.

## 4. Consequences

- **`sql_execution.md`** — SX-C3 defines read-only; SX-C6 runs a statement that is not read-only on approval; SX-A7 keeps
  writes on one DB Source.
- **`query_breakdown.md`** — QB-C12 breaks down a write statement; QB-A5 places SQL_BRIEF beside the deterministic
  breakdown.
- **`db_connection.md`** — DB-C10 is the writes setting.
- **`mcp_server_forward.md`** — MSF-C8 asks for a write on the data surface; MSF-ID9 reads the new judgment.
- **`quvibot.md`** — BOT-C30 lists a write as a card.
- **`audit_log.md`** — AU-C9 records each write attempt and its outcome.
- **`query_guard_and_predict_timeout.md`** — YJ-Q029 gains the approved-statement exemption.
- **`pipeline.md`** — SQL_BRIEF in the node table.

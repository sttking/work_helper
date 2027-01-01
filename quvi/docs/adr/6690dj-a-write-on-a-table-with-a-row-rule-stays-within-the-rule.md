# 6690dj. A write on a table with a row rule stays within the rule — Decision Record

> Date: 2026-12-29
> Decision: A write on a table with a `where` Access Rule is no longer refused outright. A plain INSERT, UPDATE or
>   DELETE of that one table, on a directly connected PostgreSQL, runs held to the rows its person may see: the rule is
>   added to the condition, and each row it leaves must satisfy the rule or the whole write rolls back. Any other
>   statement or engine is refused as before.
> Rejected: PostgreSQL row security in the customer's DB instead — a second copy of the rule that drifts from the one
>   reads use; writing a predicate for writes — the same, inside quvi-data; taking the rule off the table so it can be
>   written — the reads lose it; checking the rows with a separate SELECT before or after — another session's change
>   between the two goes unseen, and the write itself is not narrowed; rewriting every shape (joins, CTEs, MERGE, ON
>   CONFLICT) at once — each has its own way to reach a row the rule hides, and none was asked for.
> 영향 도메인: sql_execution · access_shaping · audit_log

## 1. Context

ADR [ettnq4](ettnq4-a-statement-that-is-not-read-only-runs-once-a-person-approves-it.md) refused every write on a table
with an Access Rule, because shaping assumed a SELECT: unshaped, a write deletes rows its person cannot see. `deny` and
conditional `column` rules were opened later, since they rewrite nothing. What stayed closed is the ordinary case of a
business table: each employee reads and edits their own rows, a manager all of them. Such a table could be read through
quvi and written only through some other tool.

## 2. Decision

- The rule is the one reads use. The write path shapes a one-line SELECT of the target with the read shaper and takes
  the WHERE it put there, with this person's values filled.
- UPDATE and DELETE run with `(their condition) AND (the rule)`: a row outside the rule is not touched, as if it were
  not there.
- INSERT and UPDATE answer, for every row they leave, whether the rule holds on it (`RETURNING`). One row that is false
  or unknown rolls the whole write back.
- Only the shapes this can be shown for: one target, no alias, no FROM, USING, WITH, RETURNING or ON CONFLICT, the
  target read nowhere else, every touched table known. The rest is refused. So is a rule that reads its own table: a
  subquery in `RETURNING` sees the rows as they were before the statement, and would pass a row handed to another.
- `relation` and unconditional `column` rules, Masking and encryption still refuse the write. So does a `where` rule
  that differs between live versions, or is BEST_EFFORT.

## 3. Why

**(1) Fail closed is cheap here.** A statement that cannot be held is refused with the shape that would work, and the
agent sends that one. A shape held wrongly changes rows its person cannot see, and nobody notices.

**(2) The check runs inside the statement.** The rows are judged in the transaction that writes them, so nothing can
change between the judgment and the write.

**(3) PostgreSQL first.** `RETURNING` on INSERT and UPDATE carries the answer. Other engines need another way, and each
has to be tried against a real server first.

## 4. Consequences

- **`sql_execution.md`** — SX-C6 row 4 leaves out a `where` rule that can be held; the card says that the write is held
  to the person's rows.
- **`access_shaping.md`** — the out-of-scope entry "write-side shaping" narrows to what is still refused.
- **`audit_log.md`** — a write rolled back for a row outside the rule has its own error kind.

## 5. Intended asymmetries / exceptions

- The card of such a write shows no estimated scale. The estimate is made from the statement before the rule is in it
  and would count rows the person may not see.
- The rule's values are not shown to the person or kept in the Audit Log line, which holds the statement as sent.
- A database error can still tell that a hidden row exists (a unique key already taken). Reads have the same limit.

## Appendix

### Changelog
- **2026-12-29** — Written.

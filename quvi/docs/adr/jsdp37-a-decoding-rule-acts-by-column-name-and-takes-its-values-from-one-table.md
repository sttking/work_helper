# jsdp37. A Decoding Rule acts by column name and takes its values from one table — Decision Record

> ⚠️ **Partially superseded by ADR [gj5v93](gj5v93-same-named-decoding-rules-send-the-union-of-their-columns-values.md)** (2026-11-26) — §2 "One name, one rule" and the target's values as the whole allowed list: same-named rules are now sent together with the union of their values. Acting by name and keeping the payload unchanged still hold.

> Date: 2026-11-26
> Decision: a VALUE_PENALTY rule acts at every site of its column names, whatever the table; its target `table.column`
>   only says where the allowed values come from. One name holds one rule: editing rejects a second, and two that meet
>   anyway (merge, renamed semantic column) are both left out.
> Rejected: leave out a rule whose name another table's active semantic column uses — a rule chosen for one table then
>   acted on no table; send `table.column` and have the decoding processor tell the table apart — it cannot at sites
>   before FROM, for unqualified columns over joins or inside CTEs and subqueries, and a payload version it does not
>   know fails the whole call.
> 영향 도메인: decoding_rule

## 1. Context

The screen picks a rule's target as `table.column`, while the decoding processor sees only the column name at a
comparison: its scanner keeps the last part of a qualified name and does not follow FROM or aliases. To keep a rule
from acting on another table's column of the same name, DR-I4 row 5 left a rule out whenever its semantic or physical
name was also the name of an active semantic column of another physical column. Nothing about the other table had to
have a rule; a shared name was enough. Real Semantic Layers share code column names across tables often, so rules
were silently not sent (issue #8017), and a same-named column in a table outside the Semantic Layer still got the
rule, so the guard did not even hold.

## 2. Decision

- The rule's key is its names (physical column name and semantic name, without the table). It acts at every site of
  those names.
- The target `table.column` stays as stored and means where the values come from: its Column Profile is the allowed
  list.
- One name, one rule. DR-C2 rejects a target that shares a name with another rule's. DR-I4 row 5 now leaves out both
  rules when two that would be sent share a name, which only happens when names meet outside the edit gate.
- The payload to the decoding processor does not change.

## 3. Why

- It is the shape Code Mapping already has: a Column Hint is a column name, and its collection query names the
  physical table its codes come from. The same-name risk was accepted there (CM-I8 and its out of scope).
- Telling the table apart needs table resolution while the SQL is being written. At a searched CASE in the select
  list FROM has not been written yet; an unqualified column over several joined tables has no table; CTEs and
  subqueries need scope tracking the streaming scanner does not have. Every such site still needs a fallback rule, and
  a new payload version refused by an older processor fails the SQL_AGENT call instead of skipping the rules, which
  would force a deployment order on every model server.
- What the name key costs: a same-named column with other values is pushed off values it holds, and at strength 10
  they cannot be written. That is visible to the person who sets the rule (the screen says so), unlike the old
  silent leave-out.

## 4. Consequences

- **`decoding_rule.md`** — Vocabulary gains «names» and says what a target means; DR-I4 row 5 and its Why change;
  DR-C2 gains row 5; DR-A4 says the table picks the values; new DR-A5 holds the by-name rule and its accepted risk.

## Appendix

### Changelog
- **2026-11-26** — Written.

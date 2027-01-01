# gj5v93. Same-named Decoding Rules send the union of their columns' values — Decision Record

> Date: 2026-11-26
> Decision: rules on same-named columns of different tables are written side by side and sent as one entry per name,
>   with the union of their profile values at the lowest strength. A rule whose name another active column of the
>   Version uses is sent only while that column has a sendable rule too.
> Rejected: one rule per name with the target's values alone (ADR jsdp37) — on the test server it masked `'00001'`
>   at a table whose code column shares its name with another table's column coded `1`/`2`/`3`, and the agent wrote
>   `'1'` and got no rows; collecting every same-named column's profile automatically under one rule — a rule would own several
>   profiles, and the collection screen, schedule and Operator are all one profile per rule.
> 영향 도메인: decoding_rule
> 관계: partially supersedes jsdp37 (§2 "One name, one rule")

## 1. Context

ADR jsdp37 made a rule act at every site of its names with the target's Column Profile as the allowed list, and kept
one rule per name. On the test server one table's code column (`1`, `2`, `3`) got a strength-10 rule. Another table
has a column of the same name coded `00001`–`00004` for the same things. Once the rule was sent, a test asking for one
of those things in the second table produced `WHERE <column> = '1' -- placeholder` there: the mask allowed only the
first table's codes. Code Mapping meets the same data by holding both code systems in one mapping and leaving any
registered code as written.

## 2. Decision

- A name's allowed list is the union of every active same-named column's values, each column giving its values
  through its own rule. Rules sharing a name form a group, sent whole or not at all; each name carries the lowest
  strength among the rules that send it.
- A rule is left out while one of its names belongs to an active column that has no sendable rule (`NAME_UNCOVERED`),
  judged again until none more goes.
- Editing no longer rejects a second rule on a shared name; that is how the other columns give their values.
- The payload format and the decoding processor do not change.

## 3. Why

- The union never pushes the model off a value an active column holds, which is the failure observed. It loosens the
  list for each single table; that costs help, not correctness.
- Requiring each column's own rule reuses the existing profile machinery: one target, one Operator, one schedule per
  rule. The screen and QuviBot already show per-rule collection status, so an uncovered column is visible as a rule
  that is missing.
- The lowest strength is the one no author in the group objects to.
- Tables outside the Semantic Layer remain unknown; that risk is unchanged from jsdp37.

## 4. Consequences

- **`decoding_rule.md`** — DR-I4 row 5 (coverage), row 6 and 7 (group), Also and Why; DR-C2 loses its name row;
  DR-A4 wording; DR-A5 states the union and the shapes the system has had.

## Appendix

### Changelog
- **2026-11-26** — Written.

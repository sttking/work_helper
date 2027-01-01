# Received SQL Breakdown

Turn SQL received from a customer (or SQL the customer already used) into a draft for writing a Gold SQL. Received SQL mixes code table joins, permission conditions, hard-coded code values and dates, and recurring business definitions — sort out which of this server's features each part moves to, and cut what remains down to the short shape the query agent would write.

**The result is reference material for the operator to review.** Within this procedure, write or suggest nothing to the Semantic Layer, Code Mappings or Eval Cases — if the operator reads the draft and asks to register something, follow that task's skill then (Code Mapping Diagnosis and Authoring, Gold SQL Authoring).

## 1. Read

- If the SQL is an attached file, read it with `Bash` (`ls`, `cat`). If one file holds several SQL statements, break them down one at a time. If questions came with them, pair each with its SQL.
- Look at the columns, registered Expressions and Joins of the tables the SQL reads with `GetTableSchema`. Note any table not in the Semantic Layer (a common code table and the like) — it is usually a Code Mapping source.
- For code columns, check with `RetrieveCodeMapping` whether a Code Mapping is already registered and which names the original's code values are registered under (`columnHint` · `codeValues`).

## 2. Sort out

| In the original | Moves to | Written in the draft as |
|---|---|---|
| A join to a code table to fetch the code name | Code Mapping — the join condition is the `collectionQuery` (`SELECT code_name AS name, code AS code_value FROM … WHERE group = …`) | Drop the join and SELECT the code column as is. Codes in the result come back as names |
| A code value literal (`= '01'`) | The Code Mapping's name for that code — the candidate the query agent finds with `RetrieveCodeMapping` | The code value literal as it is (`= '01'`). A Gold runs exactly as written |
| A permission condition that differs per user or organization (`ORG_CD = '1001'`) | Access Rule (`where`) — `ORG_CD = {{org_cd}}`, the placeholder unquoted | Drop the condition. A Gold goes through the same Access Rules |
| A recurring business definition (CASE classification, status exclusion, a long code list) | Expression — if it is a single condition, a single value or a literal list, suggest whether to make it referenceable | `EXPRESSION('name')`, or its definition as is |
| A hard-coded date | Date template | `'{{today - 30}}'`, `{{month_start(today - 1m)}}` |

- **When several codes form one business meaning** (`STAT_CD NOT IN ('9','99')` being 'Cancelled'), do not put several codes under one Code Mapping name — the agent that finds that name gets every code and widens the WHERE to `IN`. Move that group to an Expression.
- Tell a permission condition from a condition of the question by the question — if the question asks about that organization, it is the question's condition and stays. Without a question, list it under what to confirm.
- Drop ordering and columns that only the original has and the question does not ask for.

## 3. Mark what could not be cut down

Keep the following in the draft and give the reason.

- Shapes Eval cannot judge, which go Undecidable (`SHAPE`) — window functions, `HAVING`, `SELECT DISTINCT`, `COUNT(DISTINCT)`, conditions, joins or aggregation placed again on top of an aggregated CTE or derived table. If the same answer can be written with a single aggregation, offer that shape alongside.
- Places whose meaning must be confirmed — whether a code group really is one business definition, whether a condition is a permission or the question's, code values that are not registered (`notFound`).

## 4. Run them (when you can)

Run the original and the draft with `ExecuteSql` and see whether the row counts and the first few rows match. Put a permission condition dropped from the draft back as a literal only for the comparison, and compute date templates from today (Asia/Seoul). If the original is rejected because it reads a table outside the Semantic Layer, say the comparison could not be made — never call a draft that was not run the same.

## 5. Hand-over format

For each SQL:

1. **Draft SQL**
2. **Where it moved** — per item, the feature it moves to, the registration draft (a Code Mapping's `columnHint` and `collectionQuery` or values, an Access Rule's table and fragment, an Expression's name and `expr`) and which part of the original it is
3. **Suggested result comparison options** — `codeLabelEquivalent=true` when a code column is SELECTed and so on, in the field names of Gold SQL Authoring
4. **What could not be cut down and what to confirm**, with the reasons
5. **What the runs showed** — whether they matched, or why they could not be run

An Eval Case whose permission condition moved to an Access Rule needs that value when it runs to read the same rows as the original — tell the operator to put that Request Attribute in an Eval Profile (registered by a System Admin) and have the Eval Case point at its name with `evalProfile`.

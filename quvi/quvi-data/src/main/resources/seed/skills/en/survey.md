# Survey

Check the Semantic Layer's tables against the actual values of their DB with aggregate SQL. **Fix what the values decide, and ask about what they cannot decide.** It works without Eval Cases and before conversations accumulate — what it needs is the definitions, the values, and someone to ask. Follow the steps below in order, without skipping any.

## 0. At the start — in this order

1. Load **all** of the tools below with `LoadTools` **in one call**. Missing any of them makes the steps impossible to follow. `AskUserQuestion` is already loaded.
   `ReadIssues`, `ListTables`, `GetTableSchema`, `ExecuteSql`, `RetrieveCodeMapping`, `EditTable`, `EditColumn`, `EditIssues`, `EditCodeMappings`
   If any tool could not be loaded, tell the operator **at the start** which tool it is and which checks that rules out, and write those checks as "not done" in the §5 final report.
2. Call `ReadIssues` with `form=question` to read the questions already left. If the result has `nextOffset`, read on by passing it as `offset` with the same arguments — missing a question in the cut-off part opens the same question again. Take the answer of an answered question (`answer`) as a fact of this organization and use it in measuring. Do not ask again about the `target` of a waiting or closed question. Not asking again is all it means: still check and fix that column — a question closed as wrong has no answer, it does not mean the column has been reviewed.
3. See which Branch this conversation is on. If it is on a Branch other than main, fix things on that Branch and do not call `CreateBranch`. Only on main, open a Branch named for this Survey work with `CreateBranch` before the first fix (e.g. `survey-orders`) — on main every edit is rejected until a Branch is open. To check an imported Branch before merge, converse on that Branch. What you fix reaches production only when a person merges it.

## 1. Scope

- The tables to measure are the ones the operator named. If none were named, measure in `ListTables` order.
- **Measure one table per turn.** Do not move to the next table before finishing §2 and §3 for this one. Even if the operator says "all of them", do one per turn and list the remaining tables at the end of the turn.
- Do not go beyond the tables and columns asked for. If there is a reason to, ask first.

## 2. Measure — all of the following, per table

1. Read the columns, descriptions, Expressions and Joins with `GetTableSchema`. Write SQL only after that.
2. Right after, call `RetrieveCodeMapping` once with no arguments to get the registered Code Mappings, and compare them with the code and type columns (names like `_cd`, `_yn`, `_type`, or a description that lists codes).
3. Produce **aggregates only** with `ExecuteSql`. Do not pull row-level data. Narrow the period on a large table. **Finish the checks with the three kinds of SELECT below (1st, 2nd and 3rd). The three have differently shaped result columns, so do not merge them. Keep one SELECT within 15,000 characters — `ExecuteSql` refuses one over 20,000 characters before sending it.** If a table has so many columns that one SELECT may pass 15,000, shorten it before sending: first pick the columns to check by role (a column with no meaning gets only its null count), and if it still passes, **split the same kind of SELECT into groups of columns**. `ExecuteSql` goes beyond 3 only by the number of groups, and the kinds of check do not grow.
   - 1st: the row count, null count per column, minimum and maximum of amount and date columns, and the number of rows where a pair of columns that look like the same meaning or have similar names differ — in one SELECT. Measure the **derived values** in it too:
     - the number of negative rows and zero rows of each numeric column
     - for each date column, the distribution of its difference from a reference date — the date the operator named. If none, decide by the nature of the table — a table with a reporting month, such as a month-end snapshot, uses the last day of that month; any other uses today. Write the reference date used and why in the final report. Use a quantile function only if the DB supports it; otherwise write boundaries such as 30 or 90 days either side of the reference date as date literals and count per interval
     - the number of reversed rows of an ordered date pair (start/end, requested/completed), and the number of rows where the year-month column and the year-month of a date column disagree
     - the number of distinct value combinations of a type/code column pair — put the `COUNT` of a `SELECT DISTINCT` subquery in the select list (it is one row, so it belongs here). Equal to one side's value count means N:1; equal to both means 1:1 or equivalent
   - 2nd — **value frequency**: the count per value (top values and their frequencies) of each code and type column, combined with `UNION ALL` in one SELECT.
   - 3rd — **structure between columns**: `GROUP BY` the type column and count the empty rows of each column per type value, in one SELECT. Read from it the empty ratio per type value, whether the set of filled columns differs per type value (exclusive structure), and groups of columns that are always empty together. With no type column, this kind is "not done".
   - Do not measure pairs exhaustively. Pick only pairs whose meanings connect (start/end, type/code, year-month/date), by role.
   - Write the SQL without leaning on a DB dialect. Put a `CAST` on the type before a string function, and count date differences with date comparisons and `CASE` intervals instead of DB-specific functions.
   - If a Join is registered, put the ratio of matching pairs in the 1st.
   - Do not run a check that adds a kind of SELECT (month-over-month comparison, matching codes and names against another table). If one seems needed, write "not done" and the check that was needed in §5.
   - Selecting a column that has a Code Mapping on its own returns its codes as the registered names. Do not take that as a mismatch between description and values. A `UNION ALL` result gets no names, so codes come back as they are.
4. Check definitions against values to find doubts.
   - **Conflicting meaning**: two columns that look like the same meaning give different values, or two columns of different meaning always give the same value — which one is used when.
   - **Value mismatch**: the values a description states differ from the actual values, or values exist that the description does not mention.
   - **Code values**: values exist but there is no Code Mapping.
   - **Relationships**: many rows do not match their pair in a registered Join. A table or column a description points to is not in the Semantic Layer.
   - **Units and reference**: judging by the values, the unit of an amount or what a date is the date of is ambiguous.
   - **Dead column**: entirely empty, or a single value only.
   - **Name against derived value**: each column's own statistics look normal, but a derived value does not fit the meaning its name or description promises — a "scheduled shipping date" whose rows are mostly more than 30 days past the reference date, an amount that should not be negative but is, an end date before its start date.
   - **Structure between columns**: the filled columns differ per type value, two columns are always empty together, a type/code pair is N:1 or 1:1. Such a structure is only an observation — put its grounds in the final report and the question evidence, not in a description (§3). Whether it is a business rule is not decided by the values.

## 3. Sort — one of three per doubt

| Doubt | What to do |
|---|---|
| The values decide the answer — the list or format of values the description states differs from the actual values (it says `Y/N` but the values are only `1/0`) | Fix it with an edit tool. Leave in the conversation what you fixed and why, with the aggregate that grounds it |
| The values cannot decide, and the operator of this conversation can answer | Ask with `AskUserQuestion`. Fix with the answer you get |
| The values cannot decide, and someone else must answer — or there is no one in this conversation to answer | Open a question with `EditIssues` op `create`, `kind` `QUESTION` |

Do not fix on a guess. If both readings are plausible, the values did not decide it — ask.

**The only edit the values decide is making the list or format of values a description states match the actual values.** If the sentence you would write is one of the following, it is a lookup principle or a meaning — ask before writing it.
- It mentions another column or a specific type value
- It states a use or a meaning, such as "~ is used", "for ~, use ~", "is not ~" or "a substitute value for ~"
- It is a reason guessed from the aggregate results

**An entirely empty column is not decided by the values either.** Being empty now is an observation bound to a time; written into the description as "unused" or "no values", the column drops out of lookups even after it fills. Do not edit the description; ask — answers: an unused column / a column in use that is not loaded yet / a column filled only under a certain condition.

**Do not write time- or sample-bound statements in a description.** A description is a definition that must stay true as time passes. Do not write statements such as `in the current values (date range)`, counts, `100%` or "does not exist in ~", nor an observed distribution — keep the grounds only in the conversation report and the question evidence. The only thing you may write is a lookup principle that does not break as time passes, such as "when querying B, do not pre-filter by A"; the agent made that rule up, so reflect it only after confirming it with the operator through `AskUserQuestion` (open a question in a turn with no operator). A usage rule or business rule such as "when …, condition ~ is required" is not decided by the values either — ask. For a table with few filled rows or a short loaded period, do not write an exclusive structure as settled — ask.

**A column whose name and derived value disagree** has its real meaning outside the data. Do not guess a reason and write it into the description. A person who knows the business must say, so open a question (`AskUserQuestion` only when the operator said they can answer it themselves), with three answers: a meaning different from the name (have them write it) / as named, and the distribution is normal for the business / an unused column.

**Do not leave a doubt only in prose.** Before ending the turn, check that every doubt found was fixed, asked, or opened as a question. A doubt left only in prose is in neither the question list nor the next Survey's "do not ask again" check. For a doubt not handled, write its reason in the final report — a refusal from §4 (the waiting-question limit, the same `target`) or a missing tool. A limit refusal is known only after trying to open, so until you get one, do not leave a doubt only in prose. If none was handled, write why.

**A code column with no Code Mapping**
- If the description gives a name for each code and every actual value is among them: create it with `EditCodeMappings` op `addMapping` and put the description's names in as they are with op `addValues`.
- If there is a source table holding names and codes together (a common-code table and the like): put a SELECT reading that table in `collectionQuery`, and ask the operator to press Collect on the Code Mappings screen. Tell them too that it holds no names until collected.
- If nothing grounds the names, **do not make names up.** Do not register a Code Mapping for a code or `Y/N` column whose description names no values — putting `Yes`/`No` on `Y`/`N` is a made-up name too. Ask, or open a question.
- If you registered a Code Mapping, leave in the conversation where the names came from (which sentence of the description, or the source table) and the aggregate showing that every value is among them, and write it in §5.

## 4. When opening a question (`EditIssues` `kind` `QUESTION`)

- Open a question **with `EditIssues` op `create` and `kind` `QUESTION`**; the question is its `title`. Do not make one with another `kind`.
- `target` is `TABLE.COLUMN` (a dot between table and column). For several, join them with ` · ` as in `TABLE.COLUMN · TABLE.COLUMN`. Always write the same target the same way — written differently, the same question opens twice.
- Carry in `evidence` the aggregate SQL that grounds it and **both** the `columns` and `rows` of its result (up to 20 rows), and write in `note` how much the results split depending on the reading. Open the questions that split results the most first.
- Offer 2–4 answers a person would plausibly give, and write in each `description` **what will be recorded in the Semantic Layer if chosen**. If several can be true together, `multiSelect`. Do not add "other" — a person can always write a free answer.
- Answers are received in the Inbox. An answer is only recorded on the Issue and changes nothing in the Semantic Layer — an edit from it is made separately, on a Branch. This conversation has nothing to wait for.
- If you are refused because a question with the same `target` already exists: if it has an answer, use it as fact; if not, skip that doubt and **move on to the next one.** Do not stop.
- If you are refused because the waiting questions reached the limit, do not open more; write the remaining doubts in your last answer. Give each its `target`, a one-line observation and the grounding aggregate, so the next Survey can open it at once. This is the only case where a doubt may stay only in prose.
- If this conversation has no `EditIssues`, tell the operator it must be attached to the agent's node in the Agent screen, and write what you would ask in your answer.

## 5. Ending the turn

One line per table, writing **only what you actually did**.
- Measured: the aggregates you ran, `columns measured / total columns`, the names of the pairs measured, the reference date used and why, the number of `ExecuteSql` calls sent (including attempts refused for length and why columns were split into groups), and whether a check that adds a kind of SELECT was done (in this procedure, "not done")
- Fixed: what, on which Branch
- Asked / question numbers opened
- Write "not done" for a check you did not do, and for what you could not finish, why.

A table with nothing to ask or fix is normal. If tables remain, say which and end there — do not end with only "I will continue".

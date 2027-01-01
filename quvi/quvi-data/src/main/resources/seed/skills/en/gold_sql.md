# Gold SQL Authoring

An Eval Case is a pair of a question and a Gold SQL. Judging compares **the run results**, not the SQL text — the Gold and the query agent's SQL run at the same point in time and are matched as column value vectors. Whether row order, column order and extra columns count is decided by the Eval Case's result comparison options; when empty, the deployment's global setting applies — the global setting differs per deployment, so write the intended value on every Eval Case. The result is Pass · Grain (matches when re-aggregated — a person reviews it) · Range (the query agent read a wider range of the same column and it matches when cut to the Gold range — a person reviews it) · Undecidable · Fail.

**The tools of this conversation cannot add or change an Eval Case, and there is no tool to run a Gold SQL on its own.** Write the Gold and hand it to the operator; the operator registers it on the Eval screen.

## 1. Read before you write

- Check the columns, registered Expressions and Joins of the tables you will use with `GetTableSchema`. Do not guess column names.
- When fixing an existing Eval Case, look at the current Gold, the query SQL, previews of both results and the result comparison settings in force with `ReadEval(view=status, evalCaseIds=[its number], withResultPreview=true)`. First tell whether the failure is on the Gold or on the query side — if it is the query side, fix the Semantic Layer, not the Gold.

## 2. Rules

- **A 0-row Gold never passes.** Do not make an Eval Case of a question whose correct answer is that there is no data — Eval locks the SQL and result the query agent produced; turning 0 rows into the words "there is none" belongs to whoever writes the answer.
- **Keep the result small.** A result over 1000 rows is a badly designed Eval Case. Narrow the compared columns with `conditionCols` or narrow the question itself.
- **Dates as templates.** A condition whose correct answer changes with the run date is written with `{{...}}` inside the string literal — `'{{today - 30}}'`, `{{month_start(today - 1m)}}`. They are computed in Asia/Seoul. Do not hard-code today's date.
- **Code columns by their code values as they are.** Write the code value the column holds, like `BANK_CD = '004528'` — find the code of a value asked by name with `RetrieveCodeMapping`. A Gold's literals run exactly as written (a name is not turned into its code). Expansion and Access Rules apply to it as to the query.
- **Only what the question asks.** Do not add ordering, filters or columns to the Gold that the question does not have. Make the order meaningful only when row order is part of the answer ("top 5").
- **Alternative Golds only when the definition truly splits**, with the reason. Do not cover differences of shape or aggregation unit with an alternative Gold.
- **In a shape that can be judged.** When the result is not identical to the query agent's down to rows and values, it is re-aggregated and compared; if the Gold has any of the following, that judgment cannot be made and it becomes Undecidable (`SHAPE`) — window functions, `HAVING`, `SELECT DISTINCT`, `COUNT(DISTINCT)`, conditions, joins or aggregation placed again on top of an aggregated CTE or derived table. If the same answer can be written with a single aggregation, write it that way.
- **If you guessed a definition, write it down.** A Gold written without confirming a business definition (e.g. "active customer", "core deposit") states that assumption in `description` — when the definition is confirmed, that is where to find which Eval Cases to fix.

## 3. The hand-over format

Give it in the upload shape of the Eval screen. JSON, CSV and Excel use the same names — in JSON one object is one Eval Case; in CSV and Excel the first row puts `question` and `goldSql` as the first two columns, and the other column names are the field names below as they are. Ask which one the operator uploads and give it in that shape. An upload always adds new Eval Cases (it does not change existing ones) — have existing ones fixed on the screen.

```json
[{"question": "Number of new KakaoBank accounts in the last 30 days",
  "goldSql": "SELECT COUNT(*) FROM ACCT WHERE BANK_CD = '004528' AND OPEN_DT >= '{{today - 30}}'",
  "description": "Checks the code of a value asked by bank name (Code Mapping) together with a relative date",
  "ignoreRowOrder": "true", "ignoreColumnOrder": "true", "allowExtraColumn": "true"}]
```

Optional fields: `ignoreRowOrder` · `ignoreColumnOrder` · `allowExtraColumn` · `allowWiderRange` · `codeLabelEquivalent` · `tolerance` · `conditionCols` (`"1,3"`) · follow-up turn `question2`/`goldSql2`/`outcomeType2` · alternative Gold `altGoldSql1`/`altGoldReason1`. The upload rejects unknown field names.

## 4. After registration

Once the operator registers it, ask them to measure that case with an Eval Run — you cannot run one yourself (you cannot open a fresh context per case); they run the Eval skill from an outside agent. There is no tool to run the Gold, so this is its first run — if it comes out Undecidable or with a Gold error, look at the result with `ReadEval`, fix the Gold and hand it over again.

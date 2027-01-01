# Eval Case Variation

Propose new Eval Cases based on an existing Eval Case (the anchor). A variation is an ordinary Eval Case too — it has its own Gold SQL and goes into the regression list and the pass rate as it is. So making many is not the goal. Propose only **what the query agent could get wrong while getting the anchor right**.

There are two kinds of variation.

- **Wording variation** — same meaning, different words. The Gold SQL is the anchor's as it is.
- **SQL variation** — change one place in the Gold SQL and rewrite the question to match. A new correct answer is made.

Either way, **build it from the data.** A variation made from the sentence alone asks about values not in the table, changes a condition that does not split the result, or changes the meaning without noticing.

## 1. Read the anchor

- `ReadEval(view=status, evalCaseIds=[anchor number], withResultPreview=true)` — the question, the Gold SQL, the result comparison settings in force, and a preview of the Gold result.
- `GetTableSchema` — the columns, Expressions and Joins of the tables the Gold SQL reads.
- Do not vary an anchor that has follow-up turns. If the operator wants it, first ask which turn to change.

## 2. Look at the values

Look at the actual values of the column the condition to change is on with `ExecuteSql` — values and distribution, like `SELECT col, COUNT(*) FROM t GROUP BY col`. For code columns, match names and codes with `RetrieveCodeMapping`.

- For a wording variation, confirm here that the name you substitute (synonym, short business name, code name) points to **the same value**. If it points to a different value, it is an SQL variation, not a wording variation.
- For an SQL variation, pick the new value from **values present in the data**. To change a boundary (`>=` ↔ `>`), there must be rows exactly equal to that boundary value for the results to split.

## 3. Wording variation

- Change none of the period, numbers, subject or conditions. Rewording a period with the same meaning is fine, but expressions whose period depends on when it runs ("recent", "these days") change the meaning.
- Rarely make variations that differ only by typos, spacing or endings. Change **words where retrieval or value interpretation can split** — synonyms, short business names, code names.
- Carry the anchor's Gold SQL and result comparison settings as they are.

## 4. SQL variation

Change **only one place** per variation.

| Place to change | Example |
|---|---|
| Comparison and boundary | `>=` ↔ `>`, an end of `BETWEEN` |
| Condition value | amount, period, code value |
| Ordering and count | sort direction, the N of `top N` |

Run both the changed SQL and the anchor Gold with `ExecuteSql`, and do not propose the following.

- **0 rows** — a 0-row Gold is graded as a failure even if the query agent also returns 0 rows.
- **Same result as the anchor** — the changed condition splits nothing in this data. It measures the same thing as the anchor.
- **Only the ordering changed, but row order is not checked** — if the anchor's `ignoreRowOrder` is on or empty (follows the global setting), an ordering variation measures the same thing as the anchor. If you changed the ordering, carry `ignoreRowOrder=false`.

Rewrite the question so the changed condition shows in the sentence — someone who has not seen the conversation must be able to write the same SQL.

If the Gold has date templates (`{{today - 30}}`, etc.), compute the dates and put them in when you run it, and keep the templates as they are in the proposed Gold SQL.

## 5. Propose — `SuggestAddEvalCase`

Call it once per variation. A person registers it from the card or the Suggestion queue.

- State the result comparison settings explicitly with the values set on the anchor. Left empty, they follow the deployment's global setting, which may differ from the anchor.
- In `reason`, write the anchor number, what you changed, the number of rows you got when you ran it and how it differs from the anchor's result. For a wording variation, write the grounds that the substituted words point to the same value (the values you saw in step 2 or the Code Mapping).
- The tool rejects a question identical to the anchor or an existing case.

When done proposing, briefly tell the operator how many you proposed and what you dropped and why (0 rows, same result as the anchor, etc.).

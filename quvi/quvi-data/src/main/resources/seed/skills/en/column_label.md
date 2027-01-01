# Column Label Cleanup

A Column Label is the result column name shown in an answer's table. The name is decided in this order.

1. **Semantic Layer label** — when the result column traces back to a Semantic Layer column, that column's label.
2. **Column Label store** — without 1, the store's ACTIVE row for the result header name. A row the operator set comes before a row frozen automatically in the past.
3. Without either, no name is set. Nothing names or freezes a column automatically — a name stands only once a person sets or approves it. PENDING rows still in the store were named automatically in the past and are not used until approved.

**The operator decides.** Change only the columns the operator pointed to or the rows they chose. Even if a name looks odd while diagnosing a test, do not fix it yourself; tell the operator — a name removed from the store does not come back until a person sets one again.

## 1. See the current name and where it comes from

`ListColumnLabels(columns=[the columns the operator pointed to])`. Pass the header names as they are. `shownFrom` tells you which side to fix.

- `SEMANTIC_LAYER` — the Semantic Layer label is winning. Fixing the store will not show.
- `SEMANTIC_LAYER_DIFFERS_BY_TABLE` — a column of the same name exists in several tables with different labels. Ask the operator which table's column it is and fix it as `TableName.columnName`.
- `COLUMN_LABEL_STORE` — a store row is showing.
- `NONE_AUTHORED_ON_NEXT_ANSWER` — no name is set, and the next answer does not make one either.

## 2. Fix it — `EditColumnLabel`

The tool decides where it writes. Tell the operator the response's `target` as it is.

| The operator says | Call | Effect |
|---|---|---|
| "Call this column X" | `label="X"` | For a Semantic Layer column, the working Branch (not visible in deployed answers until merged); otherwise immediately in the store as an operator value |
| "This name is wrong, remove it" | `remove=true` | For a Semantic Layer label, cleared (Branch); for the store, the ACTIVE row is rejected (immediately) |
| "Name these columns …" (several columns, "all" included) | `labels=[{column, label}, …]` | Writes only Semantic Layer columns, to the working Branch in one go. At most 200 per call — send the rest in the next call. `items` in the response says per entry: changed, already set, not found, ambiguous or refused. Tell the operator each entry that was not written, with its reason |

For the first name of a column with no store row (`NONE_AUTHORED_ON_NEXT_ANSWER`), give `displayType` with `label` — the type its values are in the answer. Ask the operator if you cannot tell; the card shows it too.

**A store write applies only when the operator presses its confirmation card.** The call only returns what would change (`confirmRequired=true`) and raises a confirmation card in front of the operator. Do not call again to apply it and do not ask for agreement in words — tell them what the card changes (which rows are removed, reworded or pushed aside, and that it applies to the whole Universe at once) and that they apply or cancel it on the card. Re-read with `ListColumnLabels` before saying it was applied. A channel with no screen for the card (MCP) cannot apply it; tell them a person does it on the Column Label screen.

## 3. Remove or set?

- If **a name that fits only one question** ("2026 total sales", "Gangnam branch balance") has accumulated, remove it. Such a name being reused for other questions is this store's failure.
- If **the operator knows the right name**, set it (`label`) instead of removing. Removing alone leaves the column without a name.
- For **a column where a source column comes out as is**, a Semantic Layer label lasts longer than the store — it is reviewed in the version diff and used before the store. `EditColumnLabel` sends such columns to the Semantic Layer on its own.
- Setting a name on **a column whose same header is used for different calculations** (e.g. `amt` is a sales total in one answer and a cost total in another) puts that name on every answer. Tell the operator this before setting it.

## 4. Looking over, and several rows at once

When the operator says "let's look at the accumulated labels", call `ListColumnLabels()` (ACTIVE by default, newest first; `status` for PENDING, REJECTED or DEACTIVE). Rows whose `reviewedBy` is `auto-gate` were frozen automatically in the past. Pick the rows that look like names fitting only one question and show them to the operator.

When the operator asks to approve, reject or deactivate several of those rows at once, call `EditColumnLabel(ids=[those rows' id], action=APPROVE|REJECT|DEACTIVATE)`. Pass only the ids of the rows the operator chose — do not add rows they did not choose. This is a store write too, so it goes through the confirmation card in 2. The card shows each row that changes (column, wording, state now → state after); ids that are not this Universe's rows, or rows in a state the action does not take, are left out and named in the response message — tell the operator about those too.

| action | Takes rows that are | Result |
|---|---|---|
| `APPROVE` | PENDING, REJECTED | ACTIVE — used from the next answer as a row the operator set |
| `REJECT` | PENDING, ACTIVE | REJECTED — marks the wording as wrong; never brought back automatically |
| `DEACTIVATE` | ACTIVE, REJECTED | DEACTIVE — taken down without judging the wording; never brought back automatically |

Removing or setting one column's name is still `remove` or `label` in 2 — there the tool decides where it writes (Semantic Layer or store).

## 5. Who changed it, and when

For "who changed this label?" or "what changed lately?", call `ListColumnLabels(view=history, columns=[that column])` — without columns, the most recent lines of the whole Universe. Each line carries the row id, the kind of change, the wording and state before and after, and the actor. An actor of `auto-gate` is a past automatic save or freeze; any other is the person who made the change on the screen or through the agent.

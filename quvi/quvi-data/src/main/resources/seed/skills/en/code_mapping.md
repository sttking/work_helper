# Code Mapping Diagnosis and Authoring

A Code Mapping is a dictionary of (name, code value) pairs attached to one column (its Column Hint). It is used in two places. When the user says a name ("KakaoBank"), the query agent gets the registered name candidates and their code values from `RetrieveCodeMapping`, picks the one the question means and writes its code value ("004528") into the SQL itself. When no candidate fits, it does not invent one; it says so or asks. And codes in the result are shown as their registered names. The system does not turn strings in the SQL into code values — the SQL runs exactly as the agent wrote it.

**Write a Code Mapping on this conversation's Branch with `EditCodeMappings`** — ops `addMapping`, `editMapping` and `deleteMapping` for the definition, `addValues`, `deleteValues` and `editValue` for the values entered by hand. Only when that tool is not on this conversation, write Import JSON and hand it to the operator, who picks a Branch and imports it on the Code Mappings screen. Either way it goes up to main with a PR. Collecting (op `collect`) is a card a Semantic Layer Maintainer presses.

## 1. Diagnose whether it is needed

1. Find the workflow of that question with `ListWorkflows`. A query that ended with 0 rows carries the `no_data` signal.
2. Look at `sqlAttempts` and the tool calls with `GetWorkflowTrace`. A Code Mapping is needed when these hold together:
   - WHERE compared a column with a name or label string (`BANK_CD = 'KakaoBank'`), and the run succeeded but returned 0 rows or the wrong rows — that string went to the DB as written.
   - That column, as seen with `GetTableSchema`, holds code values (judge by its name, description and the shape of its values).
3. Whether a Code Mapping already exists and which code that name is registered under, see with `RetrieveCodeMapping` — called without arguments it returns the registered Column Hints; given `columnHint` and `query` (the question's words as they are) it returns the candidates and every code value. When a document or SQL states a code value (`BRNCH_CD = '0123'`), pass `columnHint` and `codeValues` to see the names registered for that code — values not registered come back in `notFound`. If it is registered and the query still missed, check in the trace whether the query agent called `RetrieveCodeMapping`, with what words, and which candidates came back.
   - It did not call it — ask the operator to check in the Agent screen that `RetrieveCodeMapping` is attached to that node. If it is attached and still not called, check that `GetTableSchema`'s description makes clear that the column holds codes.
   - It called it and no candidate fit — add the user's words (an abbreviation, an old name) as another name of the same code.
   - The right name was among the candidates and it picked another — write what tells them apart in that mapping's `description`.
4. If the failure is not about Code Mapping but about table choice or an expression, stop here and fix that instead.

Combined codes that are decided only by concatenating several columns (a product code built from line, group and product, etc.) and a name with several codes are written into the SQL by the agent too, from the `RetrieveCodeMapping` response (every code of a name, and `combinedColumns` for a combined code).

For a combined code, list the concatenated columns in order in `combinedColumns` (`table.column` separated by commas; the columns may be spread over several tables). Then in the result table the code of a column concatenated in that order (`||`, `+`, `CONCAT`) turns into a name, and the agent sees that order in the `RetrieveCodeMapping` response. A column of another table holding the same value (the branch code of an account and the branch code of the branch table) counts as the same position when the SQL's ON or a Semantic Layer Join ties them as equal. If the order differs or an expression padding the digits is involved, the code stays as it is. The `columnHint` of a combined mapping need not be one of the piece columns — use a name that does not collide (`PRODUCT_CODE`, etc.) so the piece columns can have their own Code Mappings. Anything else to keep in mind when writing SQL goes into `description`.

## 2. Write it with the tools

- If there is none, create it with op `addMapping` and add names with op `addValues`. If there is one, fix it with op `editMapping` — pass only the fields that change.
- To change the code of a name entered by hand, change it in place with op `editValue`. Collected names can be neither removed nor changed — a name entered by hand hides a collected one spelled the same.
- The rules in 3 below (`columnHint` is the exact physical name, combined codes, no name with several codes, lengths, `collectionQuery`) hold for the tools too. The tools take `combinedColumns` as an array of `table.column`, not a comma-separated string.

## 3. Without the tools, write the Import JSON

```json
{"codeMappings": [
  {"columnHint": "BANK_CD",
   "description": "Bank code — a question asked by bank name filters by this code",
   "manualValues": [
     {"name": "KakaoBank", "codeValue": "004528"},
     {"name": "Kakao", "codeValue": "004528"}
   ]}
]}
```

- `columnHint` is **the exact physical name** of the main DB column. No similar name is matched for you — if it is wrong it is registered but does nothing.
- For a combined code, include `"combinedColumns": "BR.BR_CD,ACCT.L_CD,PRD.S_CD"` as well. It needs two or more; an unreadable value goes in with only that field left empty (it stays in the import warnings).
- One Universe has one Code Mapping per Column Hint. Importing an existing Column Hint **overwrites** it — fields missing from the JSON are emptied. To fix an existing one, ask the operator to export the current Code Mapping and edit on top of it.
- If the `manualValues` key is present, it replaces the manual values as a whole (an empty array deletes them all). A manual value wins over an automatically collected value with the same name.
- Several names → one code (synonyms) is fine. The longest name goes out as the label in results. **Do not make one name → several codes** — the agent that finds that name gets every code and widens WHERE into `IN`.
- Names and codes are at most 500 characters each, with no control characters. Use only code values that actually exist in that column — if you cannot check, ask the operator to confirm.
- When there are many values and a source table holding both name and code (a common code table, etc.) exists, have them collected with `collectionQuery` (a SELECT returning the two columns name and code_value) instead of `manualValues`. The collection query does not go through the Semantic Layer; it runs as written on the physical tables of the main DB — common code tables are often left out of the Semantic Layer. If the table is not in `GetTableSchema`, do not invent table or column names; ask the operator to confirm that the table exists.

## 4. Say this when you have written it or hand it over

- A Code Mapping's definition (Column Hint, description, manual values, collection query) is written or imported into a Branch and goes up to main with a PR. Collected values are shared by the Universe — once collected, every Branch and production see the same values.
- If you included `collectionQuery`, writing or importing alone gives no values. Ask the operator to press **Collect All** once in the Code Mapping list.
- After writing or importing, check that question again — if there is an Eval Case, ask the operator to measure it with an Eval Run (run with the Eval skill from an outside agent; read the result with `ReadEval`), otherwise ask the operator to ask the same question again.

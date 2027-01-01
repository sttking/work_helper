# Federation Query

When the needed tables span several groups — read each group separately in its own dialect and store it, then combine the stored results once more.

## 1. When

When the `GetTableSchema` response comes in two or more groups, those tables cannot go into one statement together. You can tell before querying, so split from the start. If you send SQL that crosses groups as it is, `ExecuteSql` does not run it and returns which tables can be read together — that is not a failure either, but the same signal.

There is not one syntax — each group carries its own `dialect`, so write each statement in the syntax of the group it refers to.

## 2. Procedure

1. For each group, `ExecuteSql(sql, load: true)` — query in that group's dialect, narrowed to only what you need. The response brings `loadedTable` (the stored name) and `loadedColumns` together with the queried rows.
2. When storing is done, `ExecuteSql(sql)` once more — this sql refers **only to `loadedTable` names** and is written in **DuckDB syntax**. It is the statement that makes the final result with joins, aggregation and ordering.

## 3. Keep to

- **Filter before storing.** Over the storage limit nothing is stored (`load.loaded` is false) and the reason comes back along with the rows — a signal to narrow the conditions further and write again.
- Do not mix stored names and tables not yet queried in one statement — mixing is rejected. Query and store first, then combine.
- If a column with a Code Mapping is in the response's `storedAsCodes`, `rows` shows names but the stored values are codes. Compare by code value in the combining statement.
- Do not use `EXPRESSION('name')` in a statement that reads stored tables.
- Storage lives only until this question ends.
- A statement that reads stored tables can also use the system's analysis functions (p-values, regression, clustering …) — Skill `Analysis Functions`.

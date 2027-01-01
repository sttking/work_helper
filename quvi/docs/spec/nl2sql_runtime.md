# NL2SQL Runtime — Business Intent

> ID prefix: NR
> Related: ADR [`0001`](../adr/0001-smq-deprecation.md) (SMQ deprecation), `agent.md` (NodeType ↔ AgentType table),
>   `sl_version.md`, `code_mapping.md`, `semantic_layer.md`

## 1. Purpose / Why

quvi-data runs SQL for its agents and callers and keeps what a question's SQL attempts produced. It writes no SQL
itself and no answer prose: the agent that asks (quring-agent, an outside MCP client) writes the SQL and the
words. This spec settles the intent of the execution component's lifecycle, the SQL a statement goes through before it
reaches the DB, and the identity, shape, delivery and storage of a SQL result, so that nobody silently weakens the
core invariants: customer determinism (NR-I2), lifetime isolation (NR-I1) and complete-or-lazy result delivery (NR-I5).

## 2. Vocabulary

### States

| State | Meaning |
|---|---|
| inline | An item's rows travel in the response (`result.rows`). |
| lazy | An item's rows are served only through its row path (`result.ref`). |
| more | An item or a page has rows after the ones it counts or carries (`hasMore`). For an item this happens only when its source returned the leading rows and said so (PX-C14). |

### Actions

| Action | Meaning |
|---|---|
| build | Create a fresh execution component for one call. |
| discard | Drop that instance when the call ends. |
| resolve | Set the call's versionId to the active main's. |
| reject | Refuse a request or call with an explicit error. |
| validate | Check a SQL without returning data (the compile check). |
| execute | Run a SQL against the DB and return its rows. |
| stream | Read a result in batches to its end with a bounded heap. |
| keep | Store an item's rows in the result store. |
| reread | Re-execute an item's stored SQL to serve rows the store does not keep. |
| page | Serve a range of an item's rows. |
| sample | Render a SQL result for an LLM prompt surface. |

### Other terms

- **runtime configuration**: the per-call execution context — versionId, agentType, prompts, userId and the
  like.
- **execution component**: the execution instance of one call.
- **catalog context**: the Semantic Layer catalog an agent reads: semantic table, semantic column, expression and join
  graph. Code Mapping is not in it: the agent retrieves candidates with `RetrieveCodeMapping`, and results are labeled
  after execution (reverse labeling); see `semantic_layer.md`, `code_mapping.md`.
- **SQL attempt**: one SQL execution within a question. It comes into being the moment the agent settles on a SQL and
  goes through a lifecycle (generation/rewrite → validation → execution); result rows are a later product of that
  lifecycle, so they are optional. A question accumulates several attempts. A failed attempt is an attempt: it stays in
  the SQL list with its failure.
- **document lookup**: an `ExecuteSql` attempt whose statement calls a document function (`DOCUMENT_SEARCH`,
  `DOCUMENT_READ`) and so is expanded by the server and runs on DuckDB only (DOC-C4).
- **data SQL**: an item of the SQL list that is not a document lookup. A document lookup reads the answer's grounds.
- **last successful item**: the last successful item that returned rows; if none, the last successful item (document
  lookups included). Places that must show one item use it; it is not a representative but those places' common
  selection rule. The pred that Eval judges sees only data SQL (`sql_eval.md`).
- **keep window**: how many rows the result store keeps per item (NR-I17).
- **item that cannot run again**: an item with no `universeSourceId` — document lookup, federation assembly.

## 3. Invariants

#### NR-I1 · An execution component lives for one call; the isolation unit is the runtime configuration
- **Applies to**: the execution component of every quvi-data agent
- **Rule**: build one per call and discard it when the call ends; the same instance is never pooled or reused.
- **Why**: the runtime configuration bundles values that differ per call (versionId, prompts, userId, …);
  sharing one instance across concurrent calls risks cross-call state leaks. The
  configuration is nearly unique per call, so a pooling key would be nearly unique too and pooling buys little (§6).

<!-- generated: spec-links — do not edit -->
- **Code**: `ComponentFactory`
- **Tests**: `TurnStopCutsInFlightCallsTest`
<!-- /generated -->

#### NR-I2 · Customer entry resolves versionId to the active main
- **When**: a customer-facing call arrives; it never carries a versionId
- **If all**:
  - an active main version exists
- **Then**: resolve versionId to the active main's, set it in the runtime configuration as a value that cannot be left
  empty, and pass it downstream
- **Otherwise**: reject the call with an explicit error, never a silent empty
- **See**: `sl_version.md` §4 (customer client pattern)
- **Why**: a customer must see only deterministic operating results and needs no awareness of version context. Exposing
  it would let any versionId be chosen, which is production drift.

<!-- generated: spec-links — do not edit -->
- **Code**: `QuviRuntimeConfigurationProvider#buildConfiguration`
- **Tests**: `QuviRuntimeConfigurationProviderTest`
<!-- /generated -->

#### NR-I5 · SQL result data is never truncated; lazy fetch streams from materialization on
- **Applies to**: a SQL result's delivery contract, and the fetch/materialization path of every SQL attempt
- **Rule**:
  - the response contract has no lossy surface (partial data, first-N rows, preview). A large result is split off by
    lazy fetch, and one attempt's rows are either all inline or all lazy (row path); "some, cut" does not exist.
  - "large means lazy" holds on the fetch/materialization path too, not only in client transport: a large EXECUTE (data
    delivery) result is not loaded whole into the JVM heap and then filtered, but streamed in batches with a bounded heap
    *to the end*. Every row is counted; the durable store (the result row table) keeps up to the keep
    window (the first page). Rows outside the window are dropped and reached by rereading the item's statement
    (NR-I17). Every row stays reachable, so this is not truncation.
  - materialization (in-heap / spill) and whether the response carries rows inline are separate decisions; inline is
    decided by the turn's total row count (NR-C17). So a large single-source result is not refused; it is processed.
  - the one size refusal of a query result is a DB Source's result row cap, when one is set (DB-C12): a result over it
    is refused whole and no row of it is handed on (SX-C8). A refusal is not truncation; without a cap there is no
    size refusal.
  - streaming is transport-independent: JDBC uses a server-side cursor, BigQuery streams result pages as they arrive.
    The one exception is PROXY: the gateway builds the whole result and returns it, so streaming does not shrink the heap.
  - a source that returns only the leading rows and says so (PX-C14) is the one result not read to the end. The item
    carries the rows received, its `rowCount` is their count, and it is **more** (NR-C17); quvi-data does not page the source
    on its own to finish the count, and the rest is reached one page at a time through the row path (NR-I17). The
    tool response says so in a sentence as well as `hasMore`, so the agent neither totals the received rows as the
    whole nor answers from them as if complete.
  - BigQuery counts the result's total rows right after execution, so a result whose keep window and sample are full
    fetches no further pages, only that row count and the result's last rows (the end of the sample): rows outside the
    window are reached by rereading (NR-I17), so this path has no reason to fetch them. An item that must keep every row
    (it cannot run again) is fetched to the end. (In the 2026-10-19 preview, fetching every page to count 16.62
    million rows made one question take 85 minutes.)
  - a call that also does federation extraction is the same: a statement carrying a materialization intent takes this
    path on its query axis, and the size cap binds only materializing the join substrate (FED-I10); over it only the
    materialization is refused and the query result comes back as for a plain query.
  - a row-path page `limit` above the inline threshold is cut to the threshold, not refused. The applied value is in the
    response's `limit` and `offset` stays as requested. A caller advances `offset` by the rows the page carried, not by
    `limit`: a page cut by its source holds fewer rows and still has more (NR-C17).
  - the heap ceiling is the same for every call: any call holds a result in heap up to the inline threshold
    (`app.nl2sql.result-inline-threshold-rows`) and streams the rest to the result store. Streamed rows are not used to
    precompute per-column values (sum, average, min, max, …); only the total row count is counted. Computing values from
    the rows to write the answer is the receiver's job (ADR ivxzbl); quvi-data's prompt surfaces read only pages and samples
    (NR-I8).
- **Why**: a cut in the middle can show the user a wrong sum or average (quvi's data principle); the answer to payload
  explosion is lazy fetch, not truncation. A fetch that loads everything into heap dies of OOM before any threshold
  applies, so lazy must start at materialization for the principle to hold (incident: single-source large
  EXECUTE OOM). Holding unread rows in heap is memory nobody uses: in the 2026-10-19 preview a query for the whole
  provided-LOT table returned 16.62 million rows and that turn filled the heap. As on the report run path (CR-I24), what
  protects the heap is streaming, not caps or refusal. A source's own cut is different: it is its owner's policy, and
  paging around it to count would undo that policy and call the source once per page before the first answer; saying
  "more" keeps the cut visible without presenting the received rows as the whole (ADR
  [t4rq8w](../adr/t4rq8w-a-source-that-cuts-its-rows-says-so-and-quvi-passes-the-cut-on.md)).

<!-- generated: spec-links — do not edit -->
- **Code**: `Nl2sqlResultRefBuilder#apply` · `Nl2sqlResultStorageService#pageLimit`
- **Tests**: `Nl2sqlInlineRowsBudgetTest` · `Nl2sqlResultPageLimitTest` · `Nl2sqlStreamingResultStorageTest`
<!-- /generated -->

#### NR-I8 · SQL result surfaces in LLM prompts come from a single renderer; they serve comprehension, not a response or computation contract
- **Applies to**: the prompt surface on which the agent/LLM sees a SQL result: the `ExecuteSql` tool response (the
  SQL's self-correction sanity check)
- **If all**:
  - the result has more rows than one page holds
- **Then**: show one page from the start of the result, and state in a `notice` which rows it holds, that more follow and
  how to read on (below)
- **Otherwise**: show every row as is (plain envelope, no page marks)
- **Also**:
  - this surface is drawn by one renderer and one setting; the page size and its threshold ("5"/"10") are not copied
    per surface. A head-only cut hides the tail of a `GROUP BY`/sorted result (last group, total row) and can make the
    LLM *misread* it, so the lever is a stated cut plus reading on, not more rows.
  - **intended asymmetry with NR-I5**: NR-I5 (response and storage contract) forbids truncation (all inline or all
    lazy); this rule (prompt surface) allows showing a page, because quvi-data delivers every row (NR-I5) and *counting values to
    write the answer is the receiver's job* (ADR ivxzbl): the surface serves comprehension, not computation. So this
    renderer is never on the persist/response path (an item's rows, the row path); it only makes display strings. "Buy accuracy by enlarging the sample" is a forbidden move: accuracy belongs to the side that receives every row.
  - **the `ExecuteSql` response is a page, not a sample, and the agent reads on.** It carries one page from the start of
    the result as `columns` (the name list, once) and `rows` (arrays in `columns` order) (ADR 0039: column names are not
    repeated per row; the same shape as the operator agent's and MCP's `ExecuteSql`). A result that fits one page is a
    plain envelope. A rejection (compile, access rule, cross-source, materialization cap,
    predicted timeout) comes not in the result row slot but in one `rejected` slot as `{error, message, …}`. When more
    rows exist, the envelope carries `offset`, `nextOffset` and the result's number in the session `resultIndex` (FED-C7),
    and a `notice` sentence says which rows this page holds, that more follow, and how to read on (weak models took the
    first page for the whole from the numbers alone). The agent reads on by passing `resultIndex` and `offset=nextOffset` instead of `sql`.
    - reading on takes no `sql`: it **runs the statement of that number again** and returns the rows from the given
      offset (FED-C7). The tool description says so, and that without an `ORDER BY` that fixes the row order pages can
      repeat or miss rows.
    - `load` is not accepted with reading on: keeping is the first execution's job, and a reading-on
      call has no result to keep (accepting it would make the caller believe it kept, or keep only one page).
    - **page size**: the node override `resultViewMaxChars` (characters) when set, filling as many rows as fit
      (at least one), else 8,000 characters. quvi-data holds no view of the caller's conversation, so the page does
      not shrink to the caller's remaining input; the node override is where an operator sets a smaller page. Places
      that convert tokens to characters (the document read budget, DOC-C3) use one fixed ratio each, set per place
      from its content.
  - where pages part from the "enlarging the sample" ban: what a page buys is not the final figure but **the agent's next
    judgment**, and, in a turn where the agent writes the answer itself, not filling missing rows by guess. An agent given
    only a sample, even with the omission annotation, back-computed the missing months from the visible rows and the
    total and answered wrong figures (Eval Run 6501). The agent is not nudged to aggregate results small: deployments that
    must read large results as they are are the default, and whether to aggregate, narrow or read on is the agent's
    choice per question.
  - **streaming spill (NR-I5) sample**: the spill path's heap sample is the first and the result's last `size` rows,
    the end held while reading the stream. Already a sample, it gets no second head_tail split (that would cut its end as
    the result's middle); it is drawn knowing the head/tail boundary. The `ExecuteSql` response is not this sample but
    the first page of the rows just streamed and stored.
- **Why**: the same magic "5"/"10" sat in four places with different meanings and three near-identical table renderers
  were scattered, so two surfaces showed the LLM one result twice in contradictory shapes; that shape drives SQL quality
  and was never measured or standardized — the place NR-I5 explicitly left outside its contract. The
  size 5 stays as a small fixed cap. Pages are measured in characters, not rows, because at the same row count cost
  differs tens of times with column count and value length. Reading on points at a result by number, not SQL text,
  because finding by string would make the agent rewrite the statement on every page, and one different line break would
  miss. Reading on runs the statement again (ADR
  [sahp8k](../adr/sahp8k-every-agent-sql-runs-one-path-and-a-session-is-its-query-scope.md)); a rerun can reorder a result
  without `ORDER BY` per page, overlapping or dropping rows, so the agent is told before it writes the SQL. The
  default page is 8,000 characters because in a page-size comparison (2026-10-07, a 10,000-row result and questions
  solved only by reading rows, quvi #1672) a 10-row page never finished reading 100 rows — the iteration cap went on
  turning pages — while 8,000 characters solved every question, and the input spent to read the same rows was about the
  same whatever the page size.

<!-- generated: spec-links — do not edit -->
- **Code**: `PresentationConfig` · `ResultPresentation`
- **Tests**: `ComponentFactoryTest` · `QuviRuntimeConfigurationProviderTest` · `ResultPresentationTest`
<!-- /generated -->

#### NR-I9 · A SQL result carries column names and types as explicit meta, apart from the rows
- **Applies to**: every SQL result carrier and its consumers
- **Rule**: the carrier holds a column name/type header (factored once) apart from the row bodies; column keys are not
  repeated per row and the header is not inlined as keys of a value map. Consumers never derive the schema by rebuilding
  the first row's keys. The column list and types are settled independently of whether rows exist, so a 0-row result
  still keeps which columns came out with which types.
- **Why**: header-as-map-keys (a) loses type precision (decimal → string/double, timestamp loss), (b) leaves an empty
  result with no columns, so schema-only consumers fall into the correctness defect of *not knowing the columns* (no first
  row, empty key list), and (c) repeats keys per row so memory explodes on large results. An explicit header solves all
  three, and lifts the exclusion from federation/streaming/validate that custom transports' missing metadata caused. Same spirit as federation materialization taking result-set metadata as the first
  source of type (FED-I1). Representation choice and deferring Arrow: ADR
  [0039](../adr/0039-sql-result-carrier-header-row-array.md).

<!-- generated: spec-links — do not edit -->
- **Code**: `ColumnHeader` · `ColumnMetadata#skeletonFromHeader` · `SqlResult`
- **Tests**: `StoredDecimalsCountLikeTheHeapTest`
<!-- /generated -->

#### NR-I14 · A question's SQL attempts stay in order, failures included; the number is both the SQL list's and the rows'
- **Applies to**: every SQL attempt of a question and its rows
- **Rule**:
  - results are kept per execution, and the SQL that made the rows sits in the same namespace (`exec:<i>:sql`;
    identifiers NR-C22). The number counts failed attempts too, because the SQL list's `index` and the row path must use the
    same number.
  - rows are kept for **every SQL that returned rows**; no item is collected. How much each item keeps is the keep window
    (NR-I17).
  - consumers that read SQL in order to store or grade it (a saved query's sequence, Eval's pred) read neither
    failed attempts nor document lookups: a failure stays visible in the list but is not "a statement this question
    ran", and a document lookup is not a data SQL that could become Gold.
- **Why**: one question's product is sometimes not one SQL (FED-I17): N extractions and one assembly each make their own
  result. Keeping only the last SQL makes it impossible to retrace why the answer came out so, and an Assembly SQL alone
  holds only load names that resemble nothing in any corpus, so dedup judgment and operator review go blind together.
  Without a shared number a SQL and the rows it made lose each other. Mixing failures into storing makes a statement that never
  ran a rerun target.

<!-- generated: spec-links — do not edit -->
- **Code**: `Nl2sqlResultStorageService#readStatements` · `Nl2sqlResultStorageService#saveItem`
- **Tests**: `Nl2sqlStreamingResultStorageTest`
<!-- /generated -->

#### NR-I16 · A SQL stored to run again later is kept as the physical body after Semantic Layer expansion; reruns do not expand again
- **Applies to**: saved queries and the dataset definitions a report holds
- **Rule**: they share one form. The access shaping axis runs **the opposite way** and is owned by AS-I12: shaping is
  not stored but applied anew at rerun. Together the stored form is one: **after expansion · before shaping.**
- **Not covered**: Gold SQL. It is stored with only its `EXPRESSION()` calls expanded (SL-I28); semantic table and
  semantic column names stay as written and resolve at run time, as for pred (SE-I45). Gold carries relative date
  tokens (`{{…}}`) that resolve at run time too, so name expansion at registration would freeze them.
  Also a statement whose semantic tables lie on more than one DB Source: expansion runs on one DB Source (its dialect and
  schema qualification), so no single expansion covers it, and a report dataset or Data Endpoint holding one runs split
  by federation, each fragment expanded on its own DB Source at every run. It is stored as written. So is a template
  whose parameter or date place the expansion would change: storing that would freeze the place.
- **Trap**: whether a body is expanded cannot be judged from the SQL alone — a semantic table with an empty name has
  the same semantic and physical name. So the contract is not "judge whether it is expanded" but **"fix the stored form to one"**.
  Failing to judge is harmless only because **expansion is idempotent**, and that idempotence is not free: it holds
  because the Semantic Layer blocks name overlap at authoring time (SL-I5); with overlap allowed, a statement written in
  physical names would silently resolve to another semantic table. For the same reason the contract does not cover date tokens:
  their output states its own condition (a token no longer there), so applying them twice does nothing.
- **Why**: a stored item must point at the same thing when the Semantic Layer changes. Permission runs the
  opposite way because what must freeze differs from what must follow: meaning must be fixed at authoring time for a
  regression signal to stand, while permission is not "who wrote it" but "to whom rows are returned", so it belongs to
  the person at run time.

<!-- generated: spec-links — do not edit -->
- **Code**: `DbBrowseService#prepareStoredStatement` · `DbBrowseService#storedForm` · `Nl2sqlResultStorageService#readCanonicalSql` · `SavedSqlBindingService#storedForm`
- **Tests**: `ReportDatasetAndEndpointStoredFormTest` · `SavedSqlStoredFormTest` · `StoredResultRereadBoundaryTest`
<!-- /generated -->

#### NR-I17 · The result store keeps each item's first page and rereads the rest; only items that cannot run again keep every row
- **Applies to**: each item's rows in the result store, and a request for a page of them
- **Evaluation**: first matching row, top to bottom

| # | Condition | keep | page |
|---|---|---|---|
| 1 | the item cannot run again | every row; the size is bounded by the item's input cap (DOC-C3 for a document lookup, FED-I10) | from the stored rows, CSV too |
| 2 | the requested page lies inside the keep window | the first page | from the stored rows |
| 3 | otherwise | the first page | reread the range (it crosses the window by even one row) |

- **Also**:
  - the window is the size of the row path's `pageSize` (= the inline threshold), so the first page always goes out from
    the stored rows. Column meta and the total row count (`rowCount`) are kept in full; execution reads to the end and
    counts (NR-I5).
  - for an item its source cut (PX-C14) the window is the rows received, so a page past them is a reread (row 3). That
    page is **more** when the reread was cut, at the page end or by the source again.
  - a reread re-executes the item's stored-form SQL (NR-I16) by the saved-query rerun path, applying shaping and Masking
    anew for the person requesting the page (AS-I12). The DB skips the leading rows: the dialect's page clause
    (`LIMIT … OFFSET`, `OFFSET … FETCH`) is appended to the outermost query, unwrapped, so the statement's own ordering
    decides the range. `offset` has no cap. A statement the clause cannot be appended to
    (one with its own row limit, one that could not be read, MSSQL without ordering) and dialects that cannot skip inside
    a statement (Sybase ASE, SAP IQ) stream the result from the start and skip `offset` rows; PROXY, which receives the
    whole result, wraps and skips even then (Sybase ASE excepted).
  - a reread page says so (the page response's `requeriedAt`). Rows beyond the window that older turns stored are not read
    either, so a page's moment never depends on the turn's age.
  - copies do not transcribe rows beyond the window: node state records (`conversation.md`) and Eval results
    (TI-I6b) follow the same window.
- **Why**: what NR-I5 guards is completeness — never presenting values counted from cut rows as the answer — not a
  permanent copy of the result. Window plus reread leaves a way to every row and gives up only the point-in-time
  consistency of rows beyond the window. Few people page past the window to the end, and whoever needs everything takes
  the CSV. Keeping everything grows storage with result size without bound: one unconditioned list question (about 4
  million rows), repeated, filled the disk of the DB holding the text store (daquv-core/quvi#1561). With the window, a
  turn's storage is bounded by *window × item count*. Saved queries, report datasets and shared viewing already hold the
  statement, not the rows, and rerun it; rows beyond the window take the same path (ADR
  [0175](../adr/0175-nl2sql-result-store-keeps-first-page-and-rereads-the-rest.md)).

<!-- generated: spec-links — do not edit -->
- **Code**: `Nl2sqlResultRowsService#beyondWindow` · `Nl2sqlResultRowsService#page` · `Nl2sqlResultStorageService#rereadable` · `Nl2sqlResultStorageService#storedRowLimit`
- **Tests**: `Nl2sqlResultRowsServiceTest` · `StoredDecimalsCountLikeTheHeapTest` · `StoredResultRereadBoundaryTest`
<!-- /generated -->

#### NR-I18 · The agent is a client of the data surface (MCP), and its answer carries each table at its own coordinates
- **Applies to**: an agent turn that gets data through the data surface
- **Rule**:
  - **door**: the agent gets data through the door outside orchestrators use (`mcp_server_forward.md` §8, §8a), with the
    person's own first-party access token, so the data tools are exactly what the surface advertises to that person.
  - **answer**: the agent writes it. Each table it carries is addressed by the `workflowId` and `index` of the result
    that made it, and rows, downloads and report sources are reached by those coordinates. Each `MakeDataResponse`
    result of the turn rides along with the answer, so numbers reach the person as QUVI filled them, not as the model
    retyped them.
  - **end of turn**: when the last response is still empty after the retries and the turn already holds a result table,
    the turn does not end failed: it ends with those tables and one line saying no explanation was written; with no
    table it ends with the generic error answer. A failure the person must act on outside the agent (linking an MCP
    account and the like) is not folded into a result: the turn ends with that guidance as the answer.
  - **text beside calls**: text written in the same response as calls whose result holds nothing to read, after its last
    call of any other kind, is part of the answer, ahead of the text it ends with. Each tool says which of its calls
    those are; any other tool's calls never. Text written beside any other call is said before reading a result or
    before doing the work, and is not the answer.
  - **long work**: a conversation filling the window is folded by compaction: before the turn's first call when the
    continued conversation's last measured input exceeded the budget (the latest turns kept whole), before the next
    iteration when the last measured input exceeds the budget, and, when the provider returns a window overflow,
    folding and redoing that iteration.
- **Why**: we meet first what outsiders will: when the agent gets data through the outside door, that door's defects show
  daily in chat. A table that carries its own coordinate needs no shared workflow to be found again (ADR
  [m8qx2c](../adr/m8qx2c-mcp-identity-is-the-persons-token-and-the-orchestrator-is-a-client.md)). A person who got the
  tables and a one-line note is better served than one who got a generic error for an empty closing response.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

## 4. Contracts

#### NR-C9 · `GetTableSchema` returns a selective view per semantic table
- **Applies to**: a `GetTableSchema` call
- **Rule**:
  - it returns the selective view of the named semantic tables' *transformed DDL schema*: INCLUDED semantic columns
    plus the expressions that reference that semantic table's columns, with the physical aliases of SL-I3. Joins ride in each bundle's `joins` and in the prompt's `{table_list}`
    (`semantic_layer.md` §8).
  - **it is not NL2SQL-only**: the operator agent's op that reads what is registered before a Semantic Layer edit is the
    same tool (SL-C6); narrowing by question does not apply to edit consumers.
  - the identifiers an expression's `expr` body references appear in the response's columns (through that semantic
    table's INCLUDED definitions). The SMQ-era INTERNAL asymmetry (an expression body could reference a column missing from the
    schema) does not exist (ADR [0001](../adr/0001-smq-deprecation.md) §10).
  - no document table appears in the response or in the prompt's table list; documents are reached only by the document
    functions (DOC-C5).
- **Why**: the agent reads Semantic Layer curation table by table, on demand, instead of receiving all raw DDL.

<!-- generated: spec-links — do not edit -->
- **Code**: `GetTableSchemaHandler` · `SemanticSchemaBuilder#build` · `SemanticSchemaBuilder#buildGroup`
- **Tests**: `AccessColumnVisibilityTest` · `GetTableSchemaResponseShapeTest` · `SemanticSchemaBuilderExpressionPrefilterTest`
<!-- /generated -->

#### NR-C11 · The compile check runs first
- **When**: right after SQL preparation
- **If any**:
  - parsing fails
  - there is more than one statement
  - the statement is not read-only, judged by the AST root: Select, WITH…SELECT, UNION, INTERSECT, EXCEPT, a
    parenthesized SELECT and VALUES are read-only; Insert, Update, Delete, Merge, Create, Drop, Alter, Truncate and other
    write/DDL are not
  - a statement with a query root still changes something while it runs, so it is not read-only either: it has a lock
    clause or lock hint, it calls a function on the side-effect function list, it has an unquoted reserved-word alias
    that the DB would read as the start of the next statement (dialects that need no semicolon between statements), or
    it has a MySQL executable comment (`/*! … */`). The production connection is not read-only, so the root alone is
    not enough
- **Then**: reject with `compile_failed` as self-correction input, at once and with no DB round trip, so
  multi-statement, write/DDL and broken syntax are stopped before reaching the DB
- **Otherwise**: go on to execution
- **Also**:
  - the check's statement count and read-only result are the source of truth for read-only/single-statement safety. The
    policy classification (read vs write/DDL) ends inside it as one boolean, so callers need not know root expression
    types; read-only variants (UNION, INTERSECT, EXCEPT, VALUES, parenthesized SELECT) pass as policy intends. quvi-data's SQL
    execution path handles only transport; the safety policy is the entry's compile call.
  - the statement type is for diagnosis and logging only and never decides policy (the gate is the one read-only boolean).
  - where no analyzer can be built (the connection has no DB type, or there is no connection) the check is not skipped: the
    statement is refused as not judged and does not execute. The compile check is the only layer that stops a write
    before the DB, so skipping it would open a write path.
- **Why**: writes, multiple statements and broken syntax must stop before any DB round trip, and one boolean keeps the
  policy in one place.

<!-- generated: spec-links — do not edit -->
- **Code**: `SemanticSqlGateway#toExecutable` · `SqlCompiler#compile` · `SqlReadOnlyGuard#check`
- **Tests**: `SqlReadOnlyGuardTest`
<!-- /generated -->

#### NR-C12 · Preparation and transformation of an `ExecuteSql` SQL run in a fixed order
- **Applies to**: a SQL the agent wrote, before it reaches the DB
- **Rule**: the system never sends the agent's SQL to the DB as is; it applies name resolution first:
  1. **name resolution by the SQL analyzer**: first, `EXPRESSION('name')` calls are expanded to their bodies
     (`semantic_layer.md` §4: only expressions turned referenceable, only where the place fits the shape, the body's
     table names becoming the calling SQL's aliases; SL-I23 to SL-I26). A call that cannot be expanded is not executed
     and comes back `rejected` (an `error` starting with `expression_`). Then the wrapping rewrite (SL-I2,
     `semantic_layer.md` §1.5): a wrapped semantic table or semantic column name the agent used is substituted with
     the physical table or column (expanded bodies included), and a physical table name it wrote is qualified; with
     neither it is a no-op. Where the agent copied an `expr` body there is nothing to expand. The statement then meets
     the semantic schema check (SL-I69).
  2. the transformed SQL runs on the DB; the transformation meta is recorded in the trace. Literals are never changed:
     a code value is one the agent wrote after `RetrieveCodeMapping` (CM-I13).
  - when the SQL analyzer fails, preparation goes on with what it has transformed so far (the raw SQL when the first
    analysis fails), so the raw SQL really executes on the DB.
  - a failure to load Code Mapping is not such a fallback: it fails the attempt as an explicit error (CM-A14).
  - the agent need not notice how its SQL differs from what ran: results are the transformed SQL's, and a failure's error
    message includes the transformed SQL, physical names and all, as self-correction input. That is no exception to
    anything: the agent may see physical names (SL-I3).
  - **reverse labeling**: when `ExecuteSql`'s result has code columns, codeValue → name is applied per row so that the
    result returned to the agent (or shown to the user) shows labels (CM-I7).
- **Why**: the agent writes semantic names, or physical ones; the DB takes qualified physical names. Without the SQL
  analyzer there is nothing to substitute, so the raw SQL is the only choice. Code values are the agent's to write
  (CM-I13), so no step after it could correct a value it got wrong; it would only change one silently.

<!-- generated: spec-links — do not edit -->
- **Code**: `SemanticSqlGateway#rewrite`
- **Tests**: none
<!-- /generated -->

#### NR-C16 · A `sqls` item
- **Applies to**: each item of a turn's SQL list (`sqls`)
- **Rule**:
  - fields: `index` (the NR-I14 number) · `generatedSql` (the body the agent wrote, before transformation; it may hold physical names, SL-I3) ·
    `unshapedSql` (after name resolution, before access shaping: NR-I16's stored form) · `executableSql`
    (the fully transformed body, **only under `NO_EXECUTION`**, as the body the caller will run; under other options the
    shaped body holds rule expressions and permission values, so it never leaves the process, AS-I9) ·
    `universeSourceId` (the DB Source position it ran on; absent for an item that cannot run again) · `documentIndex`
    (true for a document lookup) · `loadName` (federation extraction only) · `columns[]{name, label, type,
    physicalType}` (`type` the display type, `physicalType` the type the source reported) · `result{rowCount, rows | ref,
    downloads}` · `execTimeMs` · `rewrites` (without Access Rule injections, for the same reason as `executableSql`) ·
    `queryBreakdown` · `error{code, message}`.
  - a transformation that failed midway leaves only the body up to that point. `NO_EXECUTION` items and failed items have
    no `result`.
  - rows are a column header once plus row arrays (NR-I9): `rows: [[v1, v2], …]` in `columns` order; column names are not
    repeated per row.
- **Why**: an item says what ran, where, and with what outcome, without letting shaped SQL leave the process.

<!-- generated: spec-links — do not edit -->
- **Code**: `Nl2sqlResponse#forDisplay` · `Nl2sqlSqlItem`
- **Tests**: none
<!-- /generated -->

#### NR-C17 · Inline or lazy per item, and the row path
- **Applies to**: each `sqls` item's `result`, and its row path
- **Rule**:
  - each item is inline or wholly lazy (NR-I5): `result.rows` or `result.ref{href, pageSize}`, `href` being
    `GET /workflow/{workflowId}/sqls/{index}/rows?offset&limit`.
  - the inline row threshold applies to **the turn's total**: filling from the last item toward the first, the item where
    the sum passes it and every item before are lazy. Callers do not switch the threshold.
  - the turn's serialized row characters are capped the same way (half the send-side cut target): a row count alone
    lets wide rows pass the transport limit. An unstored item over it is an `INTERNAL_ERROR` failed item, set by the
    response, not the agent.
  - a page response is also `columns` + row arrays. A page beyond the keep window (NR-I17) is a reread and carries
    `requeriedAt` (when it was reread); a stored page does not. Reading is allowed to the workflow's owner or an operator.
  - `result.hasMore` is true only for an item whose source returned the leading rows and said so (PX-C14); its
    `rowCount` is then the rows received. Such an item is always lazy, even when its rows would fit inline.
  - a page response carries `hasMore`: rows follow this page. The next page starts at this page's `offset` plus the rows
    it carried.
- **Why**: a per-item threshold would grow one response by the item count and pass the transport limit.
  An item the source cut needs its row path in the response, and an inline item has none. The row path is an operator's
  review of what the asker received, so its stored page holds the asker's rows; a stored page given to someone else
  would carry rows only the asker's Access Rules allow.

<!-- generated: spec-links — do not edit -->
- **Code**: `Nl2sqlResultRefBuilder#apply` · `Nl2sqlResultRowsService#page` · `Nl2sqlResultRowsService#pageAsViewer` · `Nl2sqlResultStorageService#rereadPage` · `WorkflowController#getRows`
- **Tests**: `Nl2sqlInlineRowsBudgetTest` · `Nl2sqlResultRowsServiceTest` · `SourceTruncatedResultTest`
<!-- /generated -->

#### NR-C18 · Downloading an item's rows
- **Applies to**: `rows.csv` and `rows.xlsx` at the same place (`GET /workflow/{workflowId}/sqls/{index}/rows.{csv|xlsx}`):
  every row of the item, masked by the viewer's judgment
- **If any**:
  - the item's rows all fit inside the keep window
  - the item cannot run again
- **Then**: page every row from the stored result
- **Otherwise**: reread: rerun the statement **once** and stream every row (never stitching pages; the rows must be of one moment)
- **Also**:
  - an item its source cut (PX-C14) is not every row, so for it the download is refused before the condition above,
    never written from the rows received. The same holds for any reader of every row of an item, such as the table
    `MakeDataResponse` fills numbers from (MSF-DC2). The refusal comes before the file starts when the item is known
    to be cut; a reread the source cuts this time is refused as well. A link offered on a viewer's behalf (a
    notification) is left out for such an item.
  - the item carries where to get them as `result.downloads`, only when its rows remain in the result store
    (inline or lazy) and its source did not cut it; an unstored item has no rows to answer with, and a cut item's
    download is refused. A file's receiver is a person, reached two ways, so
    two places:
    - `links{csv, xlsx}`: signed links a person opens (`{public-base-url}/files/rows/{token}`): that item and format
      only, for 7 days, and only for a person signed in to QUVI who stands in the answer's Universe. The asker gets
      their own rows; anyone else gets the statement run again under their own identity (Access Rules and Masking),
      even when every row is stored, and an item that cannot run again goes to the asker only. Only quvi-data signs them. A
      caller that cannot use a key (an MCP client with only a model) hands these to its person.
    - `paths{csv, xlsx}`: the REST paths above; a calling system holding a key fetches them with the same delegated
      authentication and hands them to a person.
  - a screen on the data surface gets the same file as the signed link opens, by the screen
    tool `ExportAnswerItem`: a resource its person reads on that surface with their own token (MSF-SC9).
- **Why**: a file holds the rows of one moment. A link only points; the sign-in decides who opens it, so a leaked or
  forwarded link gives nobody more than they could query themselves (ADR cqq0mc).

<!-- generated: spec-links — do not edit -->
- **Code**: `DbBrowseService#stream` · `DownloadLinkController#rows` · `Nl2sqlResultRefBuilder` · `Nl2sqlResultRowsService#allRows` · `Nl2sqlResultRowsService#allRowsAsViewer` · `Nl2sqlResultRowsService#openableAsViewer` · `Nl2sqlRowsFileService#fileAsViewer`
- **Tests**: `AllRowsRefuseSourceCutTest` · `DbBrowseStoredStreamSourceCutTest` · `Nl2sqlDownloadPathsTest` · `Nl2sqlResultRowsServiceTest` · `StoredResultRereadBoundaryTest` · `TableExportXlsxSheetRolloverTest`
<!-- /generated -->

#### NR-C22 · Result persistence identifiers
- **Applies to**: how a turn's results are stored
- **Rule**:
  - per-item bodies live in the text store (entity = workflowId) under field_names namespaced `exec:<i>:sql`,
    `exec:<i>:unshapedSql`, `exec:<i>:columns`, … (i is the NR-I14 number).
  - result **rows** live not in the text store but in the result row table `quvi_nl2sql_result_row`, at
    `(workflowId, i, N)` — N a gapless row number from 0, inside the keep window (every row for an item that cannot run
    again, NR-I17). A page reads a range of N.
  - rows that sit in the text store as `exec:<i>:row:N`, from before the result row table, are not migrated: an item with
    no rows in the result row table is read from the old place (ADR
    [fft29k](../adr/fft29k-nl2sql-result-rows-leave-the-text-store.md)).
  - **deferred option**: when a concrete need appears to *query, sort or retain on its own* per-execution meta, it moves
    additively to a separate meta table (one row per `exec`). The execution dimension is already in the field_name, so
    the move is purely additive and the row path (workflowId + index + pagination) does not break.
- **Why**: the execution number is in every identifier, so a SQL, its meta and its rows share one key.

<!-- generated: spec-links — do not edit -->
- **Code**: `Nl2sqlResultRow` · `Nl2sqlResultRowStore` · `Nl2sqlResultStorageService`
- **Tests**: `ResultRowsLiveOutsideTextStoreTest`
<!-- /generated -->

## 5. Intended asymmetries / exceptions

#### NR-A2 · The NodeType ↔ AgentType table lives in `agent.md`
- **Applies to**: which NodeType belongs to which AgentType
- **Rule**: `agent.md`'s table plus each node type's allowed-mode declaration is the ground truth. This spec covers only
  execution-component lifetime and result handling.
- **Why**: the table is the single responsibility of dispatch enforcement and admin CRUD validation and must stay apart
  from execution invariants; the same table in two specs would drift.

<!-- generated: spec-links — do not edit -->
- **Code**: `NodeType`
- **Tests**: `NodeTypeMatrixTest`
<!-- /generated -->

## 6. Out of scope

- **Pooling the execution component itself**: the isolation unit (runtime configuration) is nearly unique per call, so
  cost > benefit. Pooling is worth it only at sub-component level (e.g. the LLM provider client), outside this spec
  (implementation).
- **BOT agentType**: the console conversation's agent definition; BOT is a separate domain (that conversation's agent loop) with its own spec.
- **Writing SQL and answer prose**: the agent that asks writes both (`agent.md`); quvi-data runs the SQL and returns
  rows, and never writes words for them.
- **Conversation session and message persistence**: `conversation.md`.
- **Per-node LLM prompt/tool/response format policy, scope resolution, not taking part in main commit**: `sl_version.md` §5.
- **The catalog format in the agent prompt, and where Code Mapping's reverse labeling applies**: `semantic_layer.md` §8
  "Graph → agent prompt context", `code_mapping.md`.
- **Partial response / preview / truncation surfaces**: outside the delivery contract (NR-I5); large results are only
  split off by lazy fetch. Sampling into an *LLM prompt* is a separate surface, NR-I8's single renderer (comprehension
  surface ≠ delivery contract).
- **Result retention**: how *long* results are kept is a workflow-lifetime question, not this domain's. A
  workflow's storage is bounded by window × item count (NR-I17), so disk scales with **users, queries and Eval Runs**
  (the number of workflows), not result size; only items that cannot run again keep up to their input cap. This spec
  covers results' *identity, shape, delivery and storage amount*; retention of ordinary workflows is a separate gap
  (workflow lifetime). The cleanup scheduler cleans only test/bot workflows and collects their result store too
  (`trace.md` §6); ordinary results are kept indefinitely, an air-gap operations risk in the backlog.
  - **orphans**: results (meta and body) with no workflow row have no turn to read them, so cleanup collects them
    (`trace.md` §6). Rows left without meta by a workflow failing *before* finalize remain unsolved, with the general
    retention above (a separate lifetime sweep is needed). The rows of every SQL that returned rows are kept (NR-I14).

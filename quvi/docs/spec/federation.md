# Federation — Business Intent

> ID prefix: FED
> Related: [`analysis_functions.md`](analysis_functions.md) (the system functions the assembly statement calls);
>   ADR [0005](../adr/0005-federation-execution-model.md) (engine and topology),
>   [0100](../adr/0100-federation-engine-gate-reassessed-after-blobstore-precedent.md) (when the engine is reassessed),
>   [0099](../adr/0099-federation-substrate-medium-sql-over-authored-code.md) (join medium),
>   [0089](../adr/0089-federated-query-agent-authored-per-source-extraction.md) (per-source extraction authored by the agent),
>   [0102](../adr/0102-federation-load-name-namespace-separated-from-model-names.md) (load namespace),
>   [0111](../adr/0111-extract-returns-the-query-result-ceiling-is-load-only.md) (why the ceiling binds load only),
>   [0087](../adr/0087-tenancy-model-universe-over-sources.md) (source membership);
>   [`semantic_layer.md`](semantic_layer.md) (the semantic-table-name uniqueness the load namespace stands on).

## 1. Purpose / Why

Some questions an NL2SQL agent must answer do not end inside one backend: they **join data spread over
different physical backends**. quvi-data long sent one SQL to one connection and refused such federation as
impossible. The real reason was not difficulty but *having no neutral join substrate*.

This domain provides it: **run a partial query on each source, load each filtered slice losslessly into
embedded DuckDB inside the quvi-data JVM, and join there in DuckDB SQL.** The agent writes both the partial
queries and the join SQL **directly in the grammar of the engine that runs them**; the system translates no
dialect (FED-I3). The case is **main-A ⋈ main-B** (e.g. Oracle ⋈ Snowflake): both sides are remote and may be
large.

Federation exists not because "the data is too big, so distribute it" but because "the dialects differ, so no
common engine evaluates both sides". Small slices filtered by extraction suffice, not a heavy distributed
engine. **The agent, not the system, makes slices small**: it writes each source's Extraction SQL in that
dialect and pushes filters and aggregation to the source. The budget forces that push-down; it does
not exist to refuse. Going over returns to the agent as a rewrite signal (FED-I10), and explicit refusal remains
only at the floor no rewrite can get under.

The join happens **inside** the substrate for **inspectability**, not speed. The agent writes the statements,
and the system must **read and judge** them before running: send back a reference to something not yet
extracted without running it (FED-I13.1), and know what came from where and how many rows, so an overrun
becomes a rewrite signal (FED-I10). If the join medium were general-purpose code outside the system, both would
vanish at once, so the medium is fixed as
SQL on the substrate (FED-I18). The substrate is there so the system can hold on to what the agent wrote.

The substrate is also where quvi-data **fills in what a customer's DBMS lacks**: the functions the agent's SQL calls
for the one operation no SQL on that engine can express, such as a distribution function or an iterative fit. They
are `analysis_functions.md`'s (AF-I1); this domain owns the substrate they run on and the assembly statement that
calls them.

## 2. Vocabulary

### States

| State | Meaning |
|---|---|
| loaded | The slice sits in the substrate as a temp table under its load name, with its lineage, until its Query Scope ends. |
| not loaded | The extraction ran and its query result came back, but no temp table remains: there was no load intent, or the load was refused (FED-I10). |

### Actions

| Action | Meaning |
|---|---|
| discover | Show the agent the curated schema in read-together bundles, each with the dialect to query it in (FED-C3). |
| extract | Run one Extraction SQL, as written, on the source the system derives from it. |
| load | Move a slice into a substrate temp table, keeping comparison meaning (FED-I2). |
| assemble | Run an Assembly SQL on the substrate and return the final result. |
| run | Execute a statement through the router: single-source routing, or the federation core (FED-I13.1). |
| stream | Pass rows on batch by batch without holding all of them in heap. |
| buffer | Hold all rows of a result in heap before passing them on. |
| spill | The substrate writes data beyond its memory limit to its temp directory, which is itself bounded. |
| return | Give the agent rows in the ordinary query-result shape: all inline up to the threshold, otherwise a sample plus the exact total row count (NR-I5, NR-I8). |
| refuse | Do not run, or do not keep, what was asked, and tell the agent in semantic-space words what to change. |
| drop | Delete a temp table from the substrate. |
| open | Open a substrate connection. |
| empty | Give a report dataset no rows, with a warning, instead of running it. |
| warn | Leave a warning. |

### Other terms

- **join substrate**: the neutral engine where federation runs: embedded DuckDB inside the quvi-data JVM (ADR 0005).
- **Extraction SQL**: a SELECT the agent writes for one source in that source's dialect. It decides what to bring
  up and how much.
- **Assembly SQL**: a SELECT the agent writes over loaded slices in the substrate dialect. Joins, aggregation and
  sorting happen here, and it makes the final result.
- **Federation SQL**: one SQL statement that writes a federation (its extractions and their assembly) whole: each
  piece (a top-level CTE body or a parenthesized subquery) reads the semantic tables of one source in that source's dialect,
  and the rest is an Assembly SQL that reads the pieces by name in the substrate dialect (TI-I87). Gold, report
  datasets and Data Endpoints hold federation in this form; the shared core splits it back into pieces on every run
  (FED-I13.1).
- **slice**: the rows one Extraction SQL returns, with the question's filters already applied.
- **load intent**: the extraction's input saying a later statement will read its result (FED-C4).
- **type conformance**: the rules that keep comparison meaning (precision, timezone, date vs time, NULL
  semantics) when a source column type becomes a substrate type. The single truth is the Appendix table.
- **join key**: the column that joins two slices. The agent names it in the Assembly SQL's ON clause; the system
  does not identify it.
- **load name**: the name a slice sits under in the substrate, derived from the **name of the semantic table** the
  Extraction SQL referenced. It carries no physical table name and no source name (FED-I7).
- **lineage**: per loaded column, which semantic table and physical column it came from (FED-I7.1).
- **Query Scope**: the lifetime boundary of federation temps: one question's working range for the SQL agent; one
  session's for an agent SQL outside it (the operator tools, an MCP session): the session is the MCP session that
  carries the calls, and the scope ends once it has gone the set idle time without using it (FED-C7).
- **budget**: the per-extraction row ceiling on load (`app.federation.slice.max-rows`), set to the substrate's
  measured capacity (FED-I10).
- **bounded-refuse**: going over budget is never truncated silently; it goes back to the agent as a rewrite
  signal. Its first purpose is not refusal but making the agent narrow and rewrite that extraction, i.e. forcing
  push-down; only what no rewrite brings under the budget ends in explicit refusal (FED-I10). The name says
  "refuse" because it names the ban on *silent truncation*, not because refusal is its normal behavior.
- **tee**: one read split into a query branch, read to the end, and a load branch cut at the budget (FED-I10).
- **durable store**: where a query result goes beyond the inline threshold (NR-I5).
- **discover / query**: the agent primitives federation uses: schema lookup and SQL execution. Finding and reading
  prose is the document functions' (DOC-C4), not federation's.

## 3. Invariants

#### FED-I1 · The load type comes from the executed query's result-set metadata
- **Applies to**: the type of every loaded column
- **Rule**: the first source of type is the result-set metadata of the query that ran, whatever the source; only
  the access path differs. A standard JDBC source gives JDBC result-set metadata (`java.sql.Types`); a non-JDBC
  source such as BigQuery gives its own result-schema API. A source whose result carries no types (Salesforce) takes
  each selected column's type from its own object metadata, following the column's relationship path, and gives an
  aggregate the type its function yields. An LLM's soft type string and a guess from the values are never the first
  source.
- **Why**: NL2SQL results have schemas made on the fly by aggregates, expressions and aliases, and the result
  metadata reports even those derived columns' types, so it is exact. A soft string is unreliable, and a first-row
  guess mistypes the whole column when that row is NULL; both give silent wrong answers.

<!-- generated: spec-links — do not edit -->
- **Code**: `BigQueryService#openFederationRead` · `DuckDbHeaders` · `SalesforceService#openFederationRead` · `SoqlShape#columnTypeOf` · `SqlExecutor#executeForFederationStreaming`
- **Tests**: `FederationSalesforceMaterializeTest` · `SqlExecutorFederationBoundTest` · `TypeConformanceMapperTest`
<!-- /generated -->

#### FED-I2 · The loader loads every column losslessly and never classifies join keys
- **Applies to**: every column of every slice at load
- **Rule**: load keeps precision, timezone, date vs time and NULL semantics for every column. The loader does not
  identify or classify, at load time, which column will be a join key. The read from the source already keeps the
  declared type: a MySQL or MariaDB `TINYINT(1)` is an integer column, never read as a boolean, on every connection.
- **Why**: if the loader guessed keys, a wrong guess would be a silent wrong join. The join key is the *reason*
  this lossless rule exists, not something classified at runtime. Read as a boolean, a `TINYINT(1)` code column folds
  1, 2 and 3 into one true before any rule here sees it, and nothing errors.

<!-- generated: spec-links — do not edit -->
- **Code**: `ColumnType#fromJdbc` · `FederationSubstrate` · `JdbcDialectConfig#applyMysqlTypeProperties` · `TemporalDisplay#wallClock` · `TypeConformanceMapper`
- **Tests**: `FederationSalesforceMaterializeTest` · `FederationSubstrateTest` · `FederationSubstrateTimeLoadTest` · `JdbcDialectConfigTest` · `SliceTeeSinkTest` · `SqlExecutorFederationBoundTest` · `TypeConformanceMapperTest`
<!-- /generated -->

#### FED-I3 · Each statement is written in its engine's dialect; the system translates none
- **Applies to**: every Extraction SQL and Assembly SQL
- **Rule**:
  - the agent writes Extraction SQL in its source's dialect and Assembly SQL in the substrate dialect. The system
    does no dialect translation.
  - the agent names the join key in the Assembly SQL's ON clause; the system does not infer it. Discover shows each
    source's schema (column name, type, description), and the agent reads its meaning to pick the key.
  - when key types or representations differ across sources, the agent aligns them with CAST or normalization in
    the Assembly SQL. When the substrate validates and returns a mismatch, the agent corrects it on the next try.
  - ⚠️ **This does not hold when sources use different code systems.** CAST and normalization align notation; they
    cannot turn one code value into another, and such a join ends in zero rows, not an error, so not even a
    self-correction input arises. While that Appendix open question stands, **do not cite FED-I3 as grounds for a
    join over mixed code values.**
- **Why**: choosing keys by meaning is the agent's job; system inference turns a wrong guess into a silent wrong
  join. Translation cannot be the system's either: some translations *succeed and change meaning*, leaving the
  syntax tree identical to the original while only the row count differs, and no more faithful translator fixes
  that. Rendering fragments outward can back off ("can't move it, don't push it": the answer is the same, only the
  slice grows), but moving the whole query inward has nowhere to back off to and pushes on without confidence. The
  author already reads each source's schema and writes in its grammar, so removing the translation layer shrinks
  the surface to defend. Each engine validates, and its error feeds the agent's self-correction.

<!-- generated: spec-links — do not edit -->
- **Code**: `FederationQueryExecutor#analyzeAssembly` · `FederationQueryExecutor#assemble` · `SemanticSqlGateway#rewrite`
- **Tests**: `ExtractionIsReadInItsOwnSourceDialectTest` · `NoCrossDialectTranslationTest`
<!-- /generated -->

#### FED-I4 · The Appendix table is the single truth for load type conversion; loads are parameterized
- **Applies to**: converting a source dialect type to a substrate load type, and writing the rows
- **Rule**: the type conformance table in the Appendix is the single truth for conversion. Load uses
  parameterized batches or the DuckDB Appender, never a string-concatenated mega-INSERT.
- **Why**: conversion rules kept in one place stay consistent as dialects grow. Concatenation invites SQL
  injection, loses precision or falls into exponent notation when values become strings, and one giant statement
  causes heap OOM.

<!-- generated: spec-links — do not edit -->
- **Code**: `ColumnType#fromJdbc` · `FederationSubstrate` · `TypeConformanceMapper`
- **Tests**: `FederationSubstrateTest` · `SqlExecutorFederationBoundTest` · `TypeConformanceMapperTest`
<!-- /generated -->

#### FED-I6 · Federation temp tables are dropped when the Query Scope ends
- **Applies to**: every temp table federation loads
- **Rule**: a federation temp table is dropped when its Query Scope ends.
- **Why**: a temp is working material for one query, not a lasting asset. When the query ends its reason is gone,
  and evicting at once keeps storage from accumulating.

<!-- generated: spec-links — do not edit -->
- **Code**: `FederationSubstrate#close` · `LoadLineageRegistry#clear`
- **Tests**: `FederationSubstrateTest` · `LoadLineageTest`
<!-- /generated -->

#### FED-I7 · A slice loads under a name derived from its semantic table, in a namespace of its own
- **Applies to**: the load name of every slice
- **Rule**:
  - the load name derives from the name of the semantic table the Extraction SQL referenced, and belongs to a
    namespace separate from semantic table names. It carries neither a physical table name nor any name pointing at a source.
  - the load name is shown to the agent right after load (FED-I13.2), and the agent writes Assembly SQL with it.
  - **there are two collisions, prevented by two different things**: between load names, by semantic table
    names being unique within a Version; between the load namespace and the semantic table namespace, by the two
    being separate.
- **Why**:
  - the semantic name is the agent's primary handle (SL-I3), unique within a Version and written in schema lookups
    and SQL, so that uniqueness becomes the load namespace's; no step resolves collisions by source qualifier. A
    physical table name repeats across sources and schemas, so it cannot name a slice, and a source name would say
    which physical source a group is, which a group never says (SL-I55). The agent writes Assembly SQL
    after seeing the load result, so it never guesses a name, which is also what lets the namespaces separate.
  - with one shared namespace **one statement would mean two things**: re-reading an already loaded semantic table from
    its source with other conditions, and an Assembly SQL over the loaded one, become identical to the letter.
    The statement does not say which is meant, so whichever the judgment picks, the other gives a wrong result
    with no error. Separate namespaces put the distinction in the referenced name itself, and the judgment is
    sound without asking the agent to declare more.

<!-- generated: spec-links — do not edit -->
- **Code**: `FederationQueryExecutor#deriveLoadName` · `LoadName` · `SqlSourceRouter#reservedNames`
- **Tests**: `AssemblySqlIsNotSavedTest` · `LoadLineageTest` · `SemanticTableNamespaceTest`
<!-- /generated -->

#### FED-I7.1 · Each loaded column records its lineage for as long as the temp lives
- **Applies to**: every loaded column
- **Rule**:
  - load records, per column, which physical column of which semantic table it came from. The record has the loaded
    temp's lifetime.
  - a column from a value-changing expression (aggregate, window, CASE) has no lineage. Nor has any column of an
    extraction that contains a set operation: its values come from every branch (CM-I7).
  - lineage also holds the physical column's real table (when the Extraction SQL states it); for a column
    concatenated from several columns, its pieces (real table and physical column, in order); and the column pairs
    the Extraction SQL equates in ON or WHERE joined only by `AND`. Code Mapping's composite-column judgment
    (CM-I15) needs all three to hold on an assembly result as it does on a single statement.
- **Why**: some consumers must ask, across assembly, what a result column originally was: Code Mapping's reverse
  direction (CM-I7). With one statement the result column resolves directly; split into extraction and assembly,
  the middle breaks. No lineage on transformed columns is exact, not missing: an aggregated code value is no
  longer a code value. This record is **not the loader inference FED-I2 forbids**: it reads what the statement
  says and is never used for join decisions.

<!-- generated: spec-links — do not edit -->
- **Code**: `FederationQueryExecutor#extractAndLoad` · `LoadLineageRegistry#recordExtraction`
- **Tests**: `FederationAssemblyReverseCodeMappingTest` · `FederationSqlLineageTest` · `LoadLineageSemanticTablePerColumnTest` · `LoadLineageTest`
<!-- /generated -->

#### FED-I10 · Going over budget returns a rewrite signal; the budget is measured capacity
- **Applies to**: every extraction with load intent
- **Rule**:
  - when a slice is too big for the substrate to handle exactly within budget, it is never truncated. The normal
    path is the agent narrowing and rewriting that extraction (pushing more filters and aggregation to the
    source); explicit refusal is the floor left only when no rewrite gets under.
  - **the ceiling binds load, never the query.** The source is read to the end, only the load sink stops being fed
    at the budget, and the judgment is made once at the end with the *exact total row count*. Those rows stream
    to the durable store as the query result and are returned like any query (FED-C4, NR-I5), so over the budget
    only the load is lost and the query succeeds.
  - **spill, not stopping the fetch, keeps the heap bounded**: no branch holds rows in heap. That is why a
    refusal's row count is exact, not a lower bound ("N or more"), the condition for the concreteness the rewrite
    signal needs.
  - **refusal fires per extraction and is a rewrite signal, not the question's final answer.** It says which
    extraction went over at how many rows, concretely enough to rewrite, in semantic-space words ("table X is over
    by N rows; narrow its range"), not physical vocabulary. It is **a field of the response, not a failed tool
    call**; the same response carries the query result.
  - **a refused extraction leaves no load.** When the sink stops it already holds rows up to the budget; left in
    place, a truncated table said to be "not loaded" would be read by the following assembly, the very silent
    truncation this rule forbids. Drop it.
  - **the budget is set to the substrate's measured capacity, not an arbitrary small row count.** DuckDB runs with
    `memory_limit` and `temp_directory` so join data beyond RAM spills to disk (the normal use of single-node
    out-of-core that ADR 0005 adopted, not bringing in a standing federation server), and the slice ceiling
    (`app.federation.slice.max-rows`) is set to that capacity. Disk spill is bounded too, by
    `max_temp_directory_size`: running out of disk is part of the honest floor.
  - `memory_limit` and `max_temp_directory_size` are **per substrate instance**, and each workflowId has its own
    DuckDB, so the real budget is multiplied by the number of concurrent federation joins. Capacity settings and
    raising the slice ceiling take that concurrency into account (sizing: `/deploy-tuning` skill §2).
  - refusal happens only at the honest floor "the current infra really cannot hold it", never at "conservatively
    large" (architect principle: most bulk data must be processed).
  - query vs load is an intended asymmetry: a query, single-source or federated, can always stream its result to
    the durable store, so it has *no size refusal* of its own (NR-I5); a DB Source's result row cap (SX-C8) is that
    DB Source's refusal, set by a person, not a ceiling of this domain. The one place a ceiling stands is the load into the
    join substrate, pushed far by spill and honest refusal beyond (FED-A6).
- **Why**: silent truncation is a silent wrong answer: the user takes a partial result for the whole. A check placed after a full load hits OOM first on a slice many times the
  ceiling; OOM is an Error, so it bypasses even the agent's self-correction exception handling, the workflow dies
  without the refusal message that is the only signal able to correct the agent, and the next try repeats the
  pattern. What must not happen is *putting every row in heap*, not *reading every row*; a spill sink does the
  first and never the second. Incident: a wide-open scan with no filter returned 716,760 rows and exhausted the
  heap before the 100,000-row ceiling check, so the workflow died of OOM instead of a refusal and the agent's
  self-correction signal was cut. A refusal is a signal; OOM is silence.

<!-- generated: spec-links — do not edit -->
- **Code**: `FederationQueryExecutor#extractAndLoad` · `FederationSubstrate` · `FederationSubstrate#dropLoad`
- **Tests**: `FederationBigQueryStreamingTest` · `FederationSubstrateTest` · `SliceTeeSinkTest`
<!-- /generated -->

#### FED-I11 · One load path for every backend; no backend-specific ATTACH scanner
- **Applies to**: slice load from every backend
- **Rule**: every backend's slice loads through one path. There is no ATTACH-scanner fast path for particular
  backends.
- **See**: FED-A3
- **Why**: a scanner fast path covers only some backends (PG, MySQL), half an optimization against the open set of
  backends quvi-data meets (Oracle, Tibero, HANA, …). Keeping two paths (scanner pull vs load) costs complexity for no
  gain, while one load path covers every backend quvi-data reaches over JDBC.

<!-- generated: spec-links — do not edit -->
- **Code**: `FederationQueryExecutor#extractAndLoad` · `FederationSliceSink` · `FederationSubstrate#openSliceSink`
- **Tests**: none
<!-- /generated -->

#### FED-I11.1 · JDBC main-source slices load by fetch-batch → INSERT-batch streaming
- **Applies to**: loading a slice from a JDBC main source
- **Evaluation**: first matching row, top to bottom

| # | Condition | stream | buffer |
|---|---|---|---|
| 1 | PostgreSQL (autoCommit=false + fetchSize), MySQL/MariaDB (fetchSize=MIN_VALUE), Oracle (fetchSize), CUBRID (fetchSize), DuckDB on a file path (connection property `jdbc_stream_results`), SQLite (the driver steps one row at a time), or MSSQL with `selectMethod=cursor` | yes: each batch read from the cursor is inserted into the substrate and discarded | no |
| 2 | otherwise | yes | yes (MSSQL without that connection property, dialects with no streaming setup): the driver falls back to client-side buffering, no regression from loading all rows; FED-I10 holds whatever the dialect |

- **See**: FED-I11.4 (BigQuery)
- **Why**: pushing the budget to measured capacity (FED-I10) needs load to be bounded-heap up to the budget; raise
  the budget while load lifts everything into heap and OOM fires before the refusal check. MSSQL's need for a
  statement-level cursor has the same reason.

<!-- generated: spec-links — do not edit -->
- **Code**: `FederationQueryExecutor#streamCheckMaterialize` · `SqlExecutor#applyStreamingFetchSize` · `SqlExecutor#executeForFederationStreaming` · `SqlExecutor#withStreamingCursor`
- **Tests**: `SliceTeeSinkTest` · `SqlExecutorFederationBoundTest`
<!-- /generated -->

#### FED-I11.4 · BigQuery and Salesforce main slices stream; a load sure to overflow never starts
- **When**: a BigQuery **or** Salesforce main-source slice is extracted with load intent
- **If all**:
  - the total row count the source reports before iteration is over the budget
- **Then**: refuse the load up front: create no load table and do not open the substrate. The query branch still
  receives every row.
- **Otherwise**: stream result pages lazily into the load sink batch by batch, with the same tee as JDBC; the
  query branch receives every row
- **Also**: when the reported row count differs from the rows actually streamed, warn: the load decision leans on
  the reported value.
- **Why**: the bounded-heap motive is FED-I11.1's. But **what this source fixed first was the query result, not the
  heap**: without the tee, BigQuery extractions alone stored an empty result, so "an extraction also returns its
  query result" (FED-I10) was false for that source alone. Refusing up front is an intended asymmetry born of
  capability: a JDBC cursor cannot know the size before reading everything, so it loads up to the budget and drops;
  BigQuery can know, so it loads nothing. Reading to the end costs page round trips, not billing: BigQuery bills
  scanned bytes, already paid when the job ends. Salesforce reports the total on the first page, and each further page
  is one call against the org's daily API limit, so a load that cannot fit fetches no more pages for loading. Above a
  row threshold (`app.db-pool.salesforce-bulk-threshold-rows`) the rest is read through one Bulk API 2.0 query job
  instead of REST pages, created only when streaming starts and aborted when reading stops early or is stopped; an
  aggregate, `OFFSET` or `FIELDS()` extraction, which Bulk query does not take, stays on REST pages.

<!-- generated: spec-links — do not edit -->
- **Code**: `BigQueryService#openFederationRead` · `FederationQueryExecutor#streamCheckMaterializeBigQuery` · `FederationQueryExecutor#streamCheckMaterializeSalesforce` · `SalesforceService#BulkRows` · `SalesforceService#openFederationRead`
- **Tests**: `FederationBigQueryStreamingTest`
<!-- /generated -->

#### FED-I11.3 · Assembly results stream too
- **Applies to**: the result of every Assembly SQL
- **Rule**: the substrate's join result is received batch by batch and streamed to the durable store through **the
  same seam** as a large single-source result: inline up to the threshold, otherwise every row goes to the store
  and heap keeps only a sample and the exact total row count. Only a deployment shape without a durable store
  buffers.
- **Why**: even with the substrate running out-of-core, buffering where results leave it for heap puts the ceiling
  back; the last step would undo any bounded-heap load. Without this branch, **the same row count would go to the
  store from a single source and sit in heap from an assembly**. Federation emits results twice (the extraction's
  query branch and the assembly); only one riding the seam would be an omission, not a design.

<!-- generated: spec-links — do not edit -->
- **Code**: `FederationSubstrate#queryStreaming`
- **Tests**: none
<!-- /generated -->

#### FED-I12 · Only records with addressable join keys are federated
- **When**: data is considered for the join substrate
- **If all**:
  - it is a record with an addressable join key
- **Then**: it may be federated: extract it and load it into the substrate
- **Otherwise**: it is not a substrate object; the agent finds and reads keyless prose with the document functions
  (DOC-C1, DOC-C3)
- **Why**: federation only ever sees keyed record joins (ADR 0005 §2(6): the domain boundary is the binary
  predicate "has a key"). Keyless prose is not material for the join substrate, and finding it belongs to the
  Document Index, not this domain (§6).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### FED-I13 · The agent decides what to bring from where; the system only runs, loads and governs lifetime
- **Applies to**: every federated question
- **Rule**: which data, from which source and how much, the agent decides in Extraction SQL; the system only runs,
  loads and governs lifetime. The system neither decomposes nor rewrites the agent's statements (FED-A14), with one
  tolerance: a statement of the shape of FED-I13.1 row 1 that the SQL agent sends whole is split as that card says.
  The SQL agent is not told it may. Boundaries remain, owned by the system and unknown to the agent: load type
  preservation (FED-I1, FED-I2, FED-I4), temp lifetime (FED-I6), name qualification (FED-I7) and size ceiling
  (FED-I10).
- **Why**: decomposing in the system would mean moving the agent's statement into another engine's grammar, and
  that translation silently changes meaning (FED-I3). The premise "decomposition is mechanical work" was also half
  true: *what and how much* to bring depends on the question's intent, and the system knows schema and syntax but
  neither cardinality nor intent. The author knows both. The boundaries kept are the reverse: things the agent has
  no reason to know, since type preservation, lifetime and ceilings are an execution base unrelated to the
  question's meaning. The whole-statement tolerance is left unadvertised for the same reason the two steps exist:
  loads stay between calls, so an Assembly SQL mistake does not read the sources again, and the loaded names and
  schema are shown before the Assembly SQL is written (FED-I13.2). One statement gives up both, so it is accepted
  but not offered.

<!-- generated: spec-links — do not edit -->
- **Code**: `FederationQueryExecutor#extractAndLoad`
- **Tests**: none
<!-- /generated -->

#### FED-I13.2 · Federation runs in four steps with two round trips
- **Applies to**: the sequence of a federated question
- **Rule**: ① expose the curated schema to the agent in **read-together bundles**, each with its query dialect
  (bundles are anonymous, so no source identity is exposed). ② the agent writes Extraction SQL; the system derives
  the target source, runs it and loads. ③ expose the loaded names and schema to the agent. ④ the agent makes the
  final result with Assembly SQL. **③ rides in ②'s response; it makes no round trip of its own.**
- **Why**: at load the executed query's result-set metadata is already the first type source (FED-I1), so the
  system knows the substrate schema right after load; there is nothing to ask again. Agent round trips cost each
  question latency and money, so what is already known never becomes a round trip.

<!-- generated: spec-links — do not edit -->
- **Code**: `SemanticSchemaBuilder`
- **Tests**: none
<!-- /generated -->

#### FED-I13.1 · One federation execution core, shared by chat and report
- **Applies to**: a report dataset or a Data Endpoint rerunning a saved statement (save, refresh and call)
- **Evaluation**: first matching row, top to bottom

| # | Condition | run | empty |
|---|---|---|---|
| 1 | the statement reads semantic tables of two or more sources, each source's semantic tables only inside its own CTE or subquery (the pieces of TI-I87), **or** its pieces read one source and the statement outside them calls a distribution function the system provides on the substrate (AF-I1) | yes: split into pieces through the shared core, each piece passing the gate a single-source statement passes | no |
| 2 | the statement reads semantic tables of two or more sources and cannot be split | no: refused, with why it cannot be split | no |
| 3 | otherwise | yes, with the same router judgment and single-source routing as chat | no |

- **Also**:
  - whether to split is judged from the statement's shape alone: the sources its CTEs and subqueries read, and whether
    the statement outside them calls a distribution function (AF-I1), which no customer DB has. A piece's name, a load
    name included, plays no part. A saved statement, a Gold (TI-I87) and a person's statement (SX-I11) are judged
    alike.
  - the core (source judgment → slice fetch and load → Assembly SQL execution) is
    owned by one component, and the chat path and the report path share that one path, so *report data = chat
    data*. A report dataset and a Data Endpoint are the same saved statement and run through it alike.
  - **what is saved is always one statement, never a statement sequence.** A turn's answer that assembled loads is
    saved as one Federation SQL: every load its Assembly SQL reads becomes a CTE named by that load name, whose body is
    the Extraction SQL that made the load, and the Assembly SQL follows unchanged. When the loads came from two or
    more sources it is the shape of row 1, and the shared core splits it back into the same extractions on every
    run. When every load came from one source it reads one source: it is split the same way when its Assembly SQL
    calls a distribution function (row 1), the one reason a one-source answer is loaded (FED-A6), and otherwise it
    runs whole on that source (row 3), its Assembly SQL included.
  - **Assembly SQL is never saved alone**: it reads that turn's loaded tables, so it has no basis to run alone, and
    accepting it would give a report an empty dataset every run. Every save path refuses a statement that reads load
    names it does not define, and says to save from the answer or to write one CTE per source.
  - an answer that cannot be written as one statement is refused at save, with the reason: a load its assembly reads
    has no extraction in that turn, a load came from a conversation attachment or the Document Index (there is no
    source to read it again), or the assembly reads what a fit function computed.
  - `ExecuteSql` splits a Federation SQL the same way wherever it runs: outside the SQL agent (the operator tools and the data
    surface's direct write, MSF-ID9, and MakeDataResponse's SQL table, which runs as that `ExecuteSql`) and inside it
    (FED-I13). Each piece passes that `ExecuteSql`'s own gates, and the statement is not kept (`load`). A call that
    asks for `load` is not split: a load keeps one extraction. A statement that cannot be split is refused with why.
  - the loads of one split run live for that run only, in a scope of their own; the loads the calling turn holds are
    not touched.
  - a split run never answers a statement its sources would refuse: a piece cut from a position that takes one value
    (a scalar subquery: anywhere except after FROM or JOIN, in a FROM list, under IN, EXISTS, ANY, ALL or SOME, or as
    a set operation's operand) and loads more than one row is refused as the source DB refuses it. A single-row
    subquery returning several rows is an error there, while the substrate would answer from one of those rows.
  - each result column of a split run is traced through the load lineage to its source column for masking. A column
    whose trace breaks is masked whole when the statement touched a sensitive column, as an expression column of a
    single-source statement is. Every caller reads that touch from the text of every piece as it ran together with
    the statement outside them, never from the outer statement alone: the outer statement names only load names, and
    when it cannot be analyzed the lineage is empty as well. Every caller follows the trace each piece was judged by
    for masking (DM-I5), never the lineage Code Mapping's reverse labeling follows: a piece column made by a function,
    `CASE` or aggregate breaks the trace even when its first argument is a plain column (`COALESCE(nick_name, ssn)`),
    and a piece with no masking judgment breaks it for every column it loaded.
  - results through this core are read-only in chat and report alike (FED-I6). **No path edits a result cell**:
    chat or report, single source or federation, all only read. Editing would first need where the edited value's
    truth lives, and while that answer is "the customer DB", no edit stands here.
  - both paths close the substrate themselves (in chat, the end of the Query Scope does it).
- **Why**: one core for both paths keeps *report data = chat data*; two paths would drift apart. A saved report
  keeps one statement while federation's product is a statement sequence (FED-I17); writing the sequence as one
  Federation SQL, the shape Gold already uses (TI-I87), lets the saved form stay one statement and the core stay one,
  instead of a second, sequence-shaped dataset with its own runner. A dataset whose rows the user can change on each
  call (a period, a code) needs exactly that: the value is bound into the one statement before it is split, so it
  reaches every piece that names it.

<!-- generated: spec-links — do not edit -->
- **Code**: `AgentSqlService#read` · `FederationQueryExecutor#executeShapedStreaming` · `FederationSqlRunner#loadFragments` · `FederationSqlRunner#maskingScanText` · `FederationSqlRunner#runInto` · `FederationSqlRunner#runStreaming` · `FederationSqlStreams` · `LoadLineageRegistry#toMasking` · `ReportDatasetRunner` · `SelfStandingSqlGuard` · `SequenceComposer` · `StatementSplitter`
- **Tests**: `AgentSqlFederationSqlTest` · `AssemblyMaskingFollowsExtractionTest` · `AssemblySqlIsNotSavedTest` · `FederationSqlReportStatementTest` · `FederationSqlScalarSubqueryRowsTest`
<!-- /generated -->

#### FED-I14 · Slices share no cross-statement snapshot
- **Applies to**: the slices of one question
- **Rule**: each extraction sees its own moment's data. If source data changes between extractions, the loaded
  slices hold different moments.
- **Why**: a common snapshot across several remote engines needs vendor-only features (time travel, flashback and
  the like), so it cannot enter a vendor-neutral baseline. That federation is not one transaction is stated, not
  hidden; how to handle queries whose answer freshness can sway is a separate decision.

<!-- generated: spec-links — do not edit -->
- **Code**: `FederationQueryExecutor#extractAndLoad`
- **Tests**: none
<!-- /generated -->

#### FED-I16 · Row-level access control applies at extraction and never again after load
- **When**: an extraction runs on any source
- **If all**:
  - that source's row-level rules can be applied to this extraction
- **Then**: extract with them applied; once loaded, the rows are not filtered again
- **Otherwise**: refuse the extraction (fail-closed)
- **Why**: loaded rows are already filtered, so assembly has nothing to filter again. And load cannot be undone:
  rows that came in uncontrolled cannot be told apart later, so extraction is the **only** point of application.
  Each source having its own extraction path makes "skip one source's rules entirely" structurally impossible.

<!-- generated: spec-links — do not edit -->
- **Code**: `SemanticSqlGateway#toExecutable`
- **Tests**: none
<!-- /generated -->

#### FED-I17 · One question's product is an ordered statement sequence
- **Applies to**: what a federated question leaves
- **Rule**: the product is not one SQL statement but an ordered sequence: N extractions and 1 assembly, each kept
  with its result, so what the question did can be reconstructed later.
- **See**: FED-I20 (how evaluation judges it)
- **Why**: keeping result rows per execution unit but only the last statement that made them leaves no way to
  retrace why the answer came out so, and no way to reproduce it. What each extraction brought, and how much,
  decides a federated answer's accuracy, so those statements are as much the product as the Assembly SQL.

<!-- generated: spec-links — do not edit -->
- **Code**: `Nl2sqlResultStorageService#readDependentStatements`
- **Tests**: `SequenceConsumersSeeOnlySuccessfulDataSqlTest`
<!-- /generated -->

#### FED-I20 · Evaluation judges a statement sequence by its final result set
- **Applies to**: judging a federated answer against Gold
- **Rule**: run the sequence to the end and compare the final result set with Gold (`sql_eval.md`'s result-set
  equivalence applies as is). The extraction and assembly statements are not judged. The sequence (FED-I17) is
  **diagnostic material, not a judged object**; it lives on the Trajectory axis (`eval_infrastructure.md` §12, which
  persists tool calls with their order and arguments, so N extractions + 1 assembly remain).
- **Also**: an agent-driven run's answer is one statement (TI-I101), so there the sequence is submitted as one Federation
  SQL, each load a CTE named by its load name (FED-I13.1); an Assembly SQL alone is not taken as the answer (TI-I100).
- **Why**: "judging only the assembly lets a wrong extraction pass" is not a problem under result-set equivalence:
  if the final result is equivalent to Gold, the extraction was not wrong (`sql_eval.md` already passes an
  expression that differs from Gold but is equivalent). Comparing whole sequences would flag every other extraction
  combination giving the same answer as a mismatch, and the pass rate would stop being a signal.

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalComparisonJudge#predResultOf` · `Nl2sqlResponse#lastSuccessfulDataItem`
- **Tests**: `EvalRunTakesOneAnswerPerCaseTest`
<!-- /generated -->

#### FED-I18 · Join and post-processing run in SQL on the substrate, never in agent-written code
- **Applies to**: operations the agent writes per query
- **Rule**:
  - the join and the processing after it happen in SQL inside the substrate, not in general-purpose programming
    code the agent writes per query. System-owned, version-fixed deterministic post-processing (access shaping,
    Code Mapping's reverse conversion, …) is outside this rule; what it constrains is *operations the agent writes
    per query*.
  - ⚠️ this rule guarantees only checks of **type and form**. A *semantic* mismatch, such as sources holding the
    same entity under different code values, is not caught: types and grammar are right, so the engine raises no
    error (Appendix Open questions).
- **Why**: federation works only if the system can **step into** the agent's product. With SQL as the medium it can
  read and judge before running (FED-I13.1, FED-I16), and since loads are named objects, lineage and row counts
  remain to turn an overrun into a rewrite signal (FED-I7.1, FED-I10). With general-purpose code both become
  impossible at once: the surface is unbounded so static judgment fails, and
  intermediates turn opaque, with no name, origin or row count. Load types would also be guessed back from values
  instead of declared, reviving the failure FED-I1 blocks. The rule does not rest on the substrate being fast:
  performance and capacity were never its ground, and the answer to oversize is refusal, not a heavier medium
  (FED-I10).

<!-- generated: spec-links — do not edit -->
- **Code**: `FederationQueryExecutor#assembleStreaming` · `quvi-data/src/main/resources/seed/tools.yaml`
- **Tests**: none
<!-- /generated -->

#### FED-I19 · SQL on the substrate cannot reach resources outside it
- **When**: a substrate connection opens
- **If all**:
  - the setting that closes filesystem read and write, external file ATTACH and network applies successfully,
    right after the spill limits and functions are set (it cannot be reverted, so it goes after them)
  - the configuration lock, which freezes every setting, applies successfully as the last step of opening (it
    cannot be reverted either, so it goes after everything else)
- **Then**: open the connection
- **Otherwise**: do not open the substrate. Unlike other connection settings this is not best-effort.
- **Also**:
  - the block is unrelated to disk spill, which is internal temp. The lock is what keeps the memory,
    temp-directory-size and thread limits (FED-I10) binding: without it, a `SET` in assembly SQL could lift them.
  - the setting leaves `sniff_csv` open: it reads a local file and returns whether it exists, its column names and
    types. The substrate spills to local disk, so it cannot switch the local filesystem off as the document function
    connection does (FED-I22). On the substrate that function is closed by the compile check, which refuses a
    function on the side-effect function list (NR-C11), and every Assembly SQL passes that check before it runs.
- **See**: FED-I22 (the same seal on every connection agent SQL rides)
- **Why**: the author of statements on this connection is the **agent** (FED-I3, FED-I18). Agent SQL elsewhere
  passes Semantic Layer expansion and shaping, which narrow what it can reference; Assembly SQL passes neither and
  goes straight to the substrate. It is judged for referencing only load names (FED-I13.1), but that judgment looks
  at *table references* and cannot stop file functions, so the boundary must be engine settings, not statement
  judgment. Swallowing a failure would run agent SQL on an unhardened connection, which calls for not opening, not
  for a warning.

<!-- generated: spec-links — do not edit -->
- **Code**: `FederationSubstrate#applySpillPragmas` · `FederationSubstrate#denyExternalAccess` · `FederationSubstrate#openConnection`
- **Tests**: `FederationSqlRunnerTest` · `FederationSubstrateTest`
<!-- /generated -->

#### FED-I22 · Agent-written SQL runs only on a connection sealed against local files and the internal network
- **Applies to**: every connection on which agent-written SQL runs on an embedded DuckDB engine: the join
  substrate's assembly, and a statement that calls a document function, once the server has expanded it (DOC-C4)
- **Rule**:
  - such a connection is sealed: no function on it reaches local files or the internal network, whether `read_csv`,
    `sniff_csv`, `ATTACH`, httpfs or `COPY`. On the substrate the seal is FED-I19's.
  - a document function statement rides a fresh in-memory connection that holds no table and is closed when the
    statement ends, with a fixed memory ceiling; nothing it holds outlives the statement. It spills nothing, so its
    local filesystem is switched off as a whole: the engine itself closes file functions that the external-access
    setting leaves open, without a statement-level judgment.
- **Why**: agent SQL is the untrusted input, and a statement-level judgment looks at table references and cannot stop
  file or network functions it does not name, so the boundary is engine settings. A function list names only what is
  known, so it closes only what the engine cannot (FED-I19). A connection that outlives no statement and holds no
  table has nothing to write to or to leak from.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: `DocumentSqlRunnerTest` · `DuckDbSourceSealTest` · `FederationSubstrateTest`
<!-- /generated -->

## 4. Contracts

#### FED-C3 · discover
- **Applies to**: the discover primitive
- **Rule**: output is the curated schema (column name, type, description) in **read-together bundles**, plus **the
  dialect each bundle must be queried in**. It has no cardinality (row counts). Source identity (name, connection
  coordinates) is not exposed: bundles are anonymous and do not say which physical source they are; the only fact
  exposed is *"these go into one statement together"*. A bundle's basis is binding, not dialect. The agent reads this
  schema's meaning to choose what to bring and the join key (FED-I3, FED-I13). Read-only.
- **Why**: **without that fact the agent cannot plan the extraction-load sequence**, and the agent plans (FED-I13).
  Bundling by dialect would falsely merge two sources that share a dialect.

<!-- generated: spec-links — do not edit -->
- **Code**: `GetTableSchemaHandler` · `SemanticSchemaBuilder#build`
- **Tests**: `GetTableSchemaResponseShapeTest`
<!-- /generated -->

#### FED-C4 · extraction·load
- **Applies to**: an extraction call: one SELECT and its **load intent**
- **Evaluation**: first matching row, top to bottom

| # | Condition | extract | load | return |
|---|---|---|---|---|
| 1 | not a single SELECT statement | no: refuse | no | — |
| 2 | the statement spans two sources | no: refuse, telling the agent in semantic-space words to extract each separately | no | — |
| 3 | no load intent | yes | no | the rows |
| 4 | load intent, slice over budget | yes | no: refuse; no load remains (FED-I10) | the rows, and which extraction went over at exactly how many rows |
| 5 | otherwise | yes | yes | the load name (FED-I7), its schema (column name, type) and row count, the rows, and the loaded columns whose codes the rows show as names |

- **Also**:
  - **the target source is not an input**: the system derives it from the semantic tables the SQL references. It neither
    decomposes nor rewrites the SQL (FED-A14) and runs it as is.
  - the output is the next step's input, so there is no separate lookup round trip (FED-I13.2). **Rows ride too**,
    in the ordinary query-result shape, because the same statement may be the final answer or intermediate material
    (FED-A5). **Column descriptions do not ride**: discover already gave them, and the agent that wrote the
    Extraction SQL knows what was loaded. Read-only.
  - **the rows show codes as names, the load keeps the codes** (CM-C15, CM-I10), and no statement has its literals
    converted (CM-I13). The response therefore names those columns once; without it the agent writes the names it saw
    into the Assembly SQL and gets 0 rows or an empty join, without an error.
- **Why**: **load intent is an input** because a one-source query has the same statement shape; what differs is only
  whether a later statement will use the result, and only the author, who knows the question's structure, knows
  that. If the system guessed, one side would be wrong: loading everything puts load cost and lifetime management
  on one-source queries (FED-A6; no ceiling arises, since the query is never refused anyway, FED-I10), and loading
  nothing leaves assembly nothing to read.

<!-- generated: spec-links — do not edit -->
- **Code**: `FederationQueryExecutor#extractAndLoad` · `SqlSourceRouter#route`
- **Tests**: `ExecuteSqlLoadResponseTest` · `FederationBigQueryStreamingTest`
<!-- /generated -->

#### FED-C5 · assembly
- **When**: a SELECT in the substrate dialect references load names. Nothing declares it an assembly: referencing
  only load names is what makes it one.
- **If all**:
  - every table it references is a load name
  - it has no load intent (FED-C4)
- **Then**: assemble it as written and return the final result. No rewrite, and no Semantic Layer wrapping
  expansion either. It may call the system's functions, which compute only what the engine cannot (AF-I1). An
  execution error goes back to the agent unprocessed as self-correction input (FED-I3). Read-only.
- **Otherwise**: refuse without running it. With load intent, tell the agent that a result made from stored results
  cannot be stored again and to run the statement without load intent, computing what a later step needs in that
  same statement; without it, tell the agent to extract the table not yet queried first.
- **Why**: load names are already semantic names; mapping them to physical names would point at tables the
  substrate does not have. An assembly result is not loaded because a load name derives from the semantic table an
  Extraction SQL referenced (FED-I7), and a statement over load names references none; running it as an extraction
  instead would send load names to a source, where they are tables that do not exist.

<!-- generated: spec-links — do not edit -->
- **Code**: `AgentSqlService#refuseStoredNamesBoundForSource` · `FederationQueryExecutor#analyzeAssembly` · `FederationQueryExecutor#assembleStreaming`
- **Tests**: `AgentSqlQueryScopeTest`
<!-- /generated -->

#### FED-C6 · load
- **Applies to**: every slice load
- **Rule**: all columns load losslessly with comparison meaning kept (FED-I2, FED-I4), with the slice's result-set
  metadata as the first type source (FED-I1) and conversion by the Appendix table. The load name derives from the
  semantic table the extraction referenced (FED-I7), lineage is recorded per column (FED-I7.1), and the temp is dropped when
  the Query Scope ends (FED-I6).
- **Why**: this is the interface view of the load guarantees the invariants own.

<!-- generated: spec-links — do not edit -->
- **Code**: `FederationSubstrate#openSliceSink` · `LoadLineageRegistry` · `LoadName#derive` · `TypeConformanceMapper`
- **Tests**: `FederationSubstrateTest` · `LoadLineageTest` · `TypeConformanceMapperTest`
<!-- /generated -->

#### FED-C7 · SQL execution runs a written SELECT on the session's Semantic Layer Version, and the session is its Query Scope
- **Applies to**: the SQL execution op, called through the operator tools or an MCP session
- **Rule**:
  - runs a SELECT the operator or agent wrote on the session's Semantic Layer Version and returns the result together
    with the names (physical names included, SL-I3) and Access Rules changed just before execution — verifying Gold
    SQL, checking a value exists, checking interpretation after a rename: running a statement verbatim, literals included
    (CM-I13).
  - same tool name, arguments and execution as the query agent's: document functions, load, assembly over loaded
    slices, analysis functions, and the Query Guard gate before a statement leaves for the source DB (YJ-Q029). The
    processing before and after (name resolution, read-only judgment, Access Rule, Masking, reverse result
    mapping) passes the same gate as the DB browser editor. Unlike that editor it also meets the semantic schema check
    (SL-I69): the operator tools' statements are agent statements.
  - **the Query Scope is the session**: a loaded slice lasts across calls until the session has gone the set idle time (30
    minutes by default) without using it, then it is dropped (FED-I6).
  - a loaded slice is read only by a call under the same person, Universe and Request Attributes as the call that
    loaded it. A call in the same session under any other sees none of it, and its statement is shaped again under its
    own.
  - reading on re-runs the statement of that result number and reads from the given offset. **The number belongs to the
    session**: a result run in an earlier call is read on in a later call by the same number, and one number never
    points at a different statement.
- **Why**: the calling agent carries earlier calls' responses and numbers with it; renumbering per call would make an
  earlier number point at a different statement and silently continue a different result. One execution for every caller
  keeps a capability added for the query agent from silently missing here; a session is the only lifetime this surface
  has, and the idle limit bounds what a forgotten session holds (ADR [sahp8k](../adr/sahp8k-every-agent-sql-runs-one-path-and-a-session-is-its-query-scope.md)).
  A loaded slice holds rows already filtered by the loading call's Access Rules and assembly applies none, while Request
  Attributes and the Universe are read anew on every call (AS-C4), so a slice read under another identity would show
  rows that identity's rules exclude.

<!-- generated: spec-links — do not edit -->
- **Code**: `AgentSqlService#closeIdleScopes` · `AgentSqlService#keptScope` · `AgentSqlService#read` · `AgentState#recordExecutedSql` · `DbBrowseService` · `ExecuteSqlHandler` · `RequestAttributes#fingerprint`
- **Tests**: `AgentSqlFederationSqlTest` · `AgentSqlKeptResultIdentityTest` · `AgentSqlQueryScopeTest` · `ExecuteSqlContinuationTest`
<!-- /generated -->

## 5. Intended asymmetries / exceptions

#### FED-A3 · No backend-specific ATTACH optimization, on purpose
- **Applies to**: slice load
- **Rule**: from code alone, "PG and MySQL could pull faster with an ATTACH scanner; why not?" It is intended
  (FED-I11).
- **Why**: it would not cover the open set of backends and would double the load paths.

<!-- generated: spec-links — do not edit -->
- **Code**: `FederationQueryExecutor#extractAndLoad` · `FederationSubstrate#openSliceSink`
- **Tests**: none
<!-- /generated -->

#### FED-A4 · The loader gives join keys no special treatment
- **Applies to**: slice load
- **Rule**: from code alone, "why not identify and index key columns if a join follows?" It is intended: every
  column loads losslessly alike (FED-I2), and choosing keys is the agent's job, not the loader's (FED-I3).
- **Why**: inferring keys at load is itself the risk of a silent wrong join.

<!-- generated: spec-links — do not edit -->
- **Code**: `FederationSubstrate#createTable` · `TypeConformanceMapper`
- **Tests**: none
<!-- /generated -->

#### FED-A5 · Extraction and a one-off query are the same tool, split by argument
- **Applies to**: the agent's query tool
- **Rule**: from code alone, "wouldn't a separate extraction tool be cleaner?" It is intended: the split is an
  argument (load intent, FED-C4), not a tool name.
- **Why**: one question's product is already split by execution unit (FED-I17); separate tools would split that
  axis in two, and the same statement would pile up in a different place depending on the tool it went to. And the
  split rests on the author's plan, not the statement: the same SELECT may be the final answer or intermediate
  material.

<!-- generated: spec-links — do not edit -->
- **Code**: `ExecuteSqlArgs#wantsLoad` · `quvi-data/src/main/resources/seed/tools.yaml`
- **Tests**: none
<!-- /generated -->

#### FED-A6 · Single source uses the source dialect, federation the substrate dialect
- **Applies to**: the grammar the agent writes in
- **Rule**: from code alone, "why not unify everything on the substrate?" It is intended; the agent moves between
  two grammars. Neither side has a size refusal: both stream query results to the durable store (NR-I5), and the
  ceiling binds load only (FED-I10).
- **Why**: putting the substrate under a one-source query buys nothing and costs load and lifetime management. The one
  thing it does buy is the system's functions (AF-I1, AF-I2): a one-source question that wants it stores its result with
  `load` first — the author decides, as for any load (FED-C4).

<!-- generated: spec-links — do not edit -->
- **Code**: `FederationQueryExecutor#analyzeAssembly`
- **Tests**: none
<!-- /generated -->

#### FED-A11 · Load names carry no source qualifier
- **Applies to**: load names
- **Rule**: from code alone, "if two sources have the same table name, won't loads collide?" It is intended: a load
  name that is a semantic table name cannot collide (FED-I7), since semantic table names are unique by `(versionId, name)`. The one
  value that points at a source is the Universe–source binding; its `alias` is retired (ADR
  [0097](../adr/0097-binding-alias-retired.md)).
- **Why**: a qualifier would show the agent how many sources are bound, which the Semantic Layer chose to hide.

<!-- generated: spec-links — do not edit -->
- **Code**: `LoadName#derive` · `SqlTableResolver#reservedNames` · `UniverseSource`
- **Tests**: `LoadLineageTest`
<!-- /generated -->

#### FED-A13 · Slices may grow, yet the refusal ceiling is not lowered
- **Applies to**: the budget (FED-I10)
- **Rule**: with no system layer pushing filters down by parsing, unfiltered extractions may increase, but FED-I10's
  boundary stays. The cost is taken as **frequency of honest refusal**, not accuracy.
- **Why**: filtering on the way in is now the author's job, and the author knows the question's intent, which the
  system does not.

<!-- generated: spec-links — do not edit -->
- **Code**: `FederationQueryExecutor#streamCheckMaterialize` · `FederationSubstrate#getSliceMaxRows` · `quvi-data/src/main/resources/application.yml`
- **Tests**: none
<!-- /generated -->

#### FED-A14 · Not even a key set from a loaded slice narrows an extraction on the system's side
- **Applies to**: who narrows an extraction
- **Rule**: from code alone, "the keys are already loaded; why not push them into the next extraction?" The system
  does not narrow an extraction by any means, including the keys of a slice already loaded. The agent narrows by
  writing conditions and aggregation into its own SQL, and an overrun comes back as FED-I10's rewrite signal.
- **Why**: system-side semi-join reduction (wrap the agent's SQL, add `IN (…)` of loaded keys) was tried and
  retired. Wrapping the agent's SQL is grammar the system writes in each source's dialect, and it broke where the
  agent could not see it: an error from a statement the agent did not write gives self-correction nothing to fix.
  The agent also reached for it where a plain range condition was enough. Since the budget is the substrate's
  measured capacity (FED-I10), what is left without it, a large join that only a key set could narrow, is the
  honest floor (FED-A13), not a gap.

<!-- generated: spec-links — do not edit -->
- **Code**: `ExecuteSqlArgs` · `FederationQueryExecutor#extractAndLoad`
- **Tests**: none
<!-- /generated -->

## 6. Out of scope

- **Finding and reading keyless prose.** Federation sees only keyed records (FED-I12). Prose is found and read
  through the Document Index (`document.md`), not this domain.
- **Bringing in and running a standing federation server** (Trino, Spark, StarRocks, Doris, Ray, …). ADR 0005 §2(3)
  leaves it out of the base. When a customer already runs such an engine, it is only delegated to as a JDBC backend.
- **System query planning.** The system does not decide what to bring from which source or how much: no
  cardinality-based join ordering, no predicate analysis, duplication or removal (FED-I13). It runs the author's
  extractions as written (FED-A14). A resulting large slice gets an honest refusal (FED-I10).
- **Joins where both sides are large with no selective filter.** Which side to shrink first and how far to allow it
  is settled between the author's judgment and the refusal ceiling; this spec sets no separate guardrail.
- **The form of the federation implementation.** Loader, substrate connection and temp management are code
  decisions; the spec holds only what is guaranteed (§3, §4). **Replacing the load *mechanism* (today row-batch
  INSERT streaming, FED-I11.1) with DuckDB Arrow zero-copy load (register an Arrow stream → CTAS) is a deferred
  choice inside that code decision.** Its trigger is growing federation load, and after it FED-I1, FED-I2, FED-I4
  and FED-I11 (one load path, bounded heap) still hold. Why Arrow is confined to this one boundary instead of being
  the standing carrier: ADR [0039](../adr/0039-sql-result-carrier-header-row-array.md).

## Appendix

### Type conformance table (the single truth for load conversion)

The rules for moving a source dialect type to a DuckDB type when a slice loads. The first type source is the
executed query's result-set metadata (`java.sql.Types`, FED-I1); load uses parameterized batches or the DuckDB
Appender (FED-I4). The first draft was ADR 0005 Appendix A's "right direction" column.

> **The type source passes through the SQL result carrier header** (ADR
> [0046](../adr/0046-sql-result-carrier-source-type-and-custom-wire-cutover.md) decision C). The header records the
> result-set metadata **faithfully** (the type as the source said it: exact token plus precision/scale), and the
> DuckDB load types below **derive** from it. FED-I1, FED-I2 and FED-I4 hold, and this table's lossy conversions
> (scale=0 → `HUGEINT`/`BIGINT`, unclassified → `VARCHAR`) **stay inside federation as an honest reflection of
> substrate limits**: the carrier keeps the source type from before that folding, so consumers that skip
> federation get full precision.
>
> ⚠️ **The DECIMAL precision budget is not a clamp.** BigQuery `BIGNUMERIC` (≤76,38) loads as `DECIMAL(38,9)`: not
> "clamped to 38" but **a deliberate compromise that leaves an integer-part budget**. Taking min() of the source
> precision as is gives `DECIMAL(38,38)` (no integer digits), and every value with an integer part breaks in CAST.
> Deriving from the carrier keeps this budget rule.

| Source type | DuckDB load type | Meaning to keep |
|---|---|---|
| Oracle `NUMBER`, `NUMBER(38)` | `DECIMAL(p,s)`; scale=0 gives `HUGEINT`/`BIGINT`. Unspecified precision/scale (0,-127), `FLOAT` (126,-127) and unconstrained `numeric` (0,0) give `DECIMAL(38,9)` (budget rule), never folded to an integer | precision and integrality (double loses 38 digits down to 15–16; folding the unspecified to an integer rounds off the fraction) |
| `DECIMAL`/`NUMERIC(p,s)` | `DECIMAL(p,s)` carrying the original `(p,s)`; a scale above the precision (Oracle `NUMBER(3,5)`, PostgreSQL `numeric(3,5)`) widens to `DECIMAL(s,s)`, never narrows the scale | avoids truncation to DuckDB's default `DECIMAL(18,3)`; narrowing the scale to the precision cuts 0.00123 to 0.001 |
| `TIMESTAMP WITH TIME ZONE` | `TIMESTAMPTZ` | timezone (loading as `TIMESTAMP` loses it) |
| `DATE` / `TIME` | `DATE` / `TIME`, kept apart | date ≠ time (never merged into `TIMESTAMP`); a `TIME` keeps its wall-clock value to the millisecond, never shifted by the server's timezone |
| integer / floating (`INTEGER`/`BIGINT`/`DOUBLE`/`FLOAT`) | type of equal width | width, judged by exact type token, not substring match |
| unsigned integer (`UTINYINT`/`USMALLINT`/`UINTEGER`/`UBIGINT`/`UHUGEINT`) | the same unsigned type | sign and range (a signed type of equal width overflows) |
| `TIME WITH TIME ZONE` | `TIMETZ` | timezone (loading as `TIME` loses it) |
| `INTERVAL` | `INTERVAL` | interval arithmetic (a string cannot be added to a date) |
| binary (`BINARY`/`BLOB`) | `BLOB` | bytes, not text |
| `UUID` / `JSON` | `UUID` / `JSON` | the type itself, so comparison and extraction functions still apply |
| boolean | `BOOLEAN` | — |
| fixed-width `CHAR`/`NCHAR` | `VARCHAR`, trailing spaces removed | the pad is filling, not value; loaded as it is, `'C001      '` never equals the same code in a `VARCHAR` column, in a join or a filter, and no error says so. Leading spaces and a `VARCHAR`'s own trailing spaces are values and stay |
| other / string (including nested `LIST`/`STRUCT`/`MAP`, whose values already arrive as JSON text) | `VARCHAR` | — |

Rules: (1) types are judged by **exact type token**, the one the carrier header recorded from the result-set
metadata (`java.sql.Types`), never by substring match (whether it "contains INT" misclassifies `POINT`, `MINT`).
(2) Guessing from the first row's actual value types is never the first type source.

The table is keyed on JDBC `java.sql.Types`. A non-JDBC source (BigQuery, …) maps from its own type system keeping
the same meaning (precision, timezone, date vs time, NULL). In particular, converting BigQuery `NUMERIC`/`BIGNUMERIC`
to double loses precision and is forbidden (a mistake prior art made).

Salesforce maps from the object metadata's field types:

| Field type | Source type it loads as | Meaning to keep |
|---|---|---|
| `id`, `reference`, `string`, `picklist`, `multipicklist`, `textarea`, `email`, `phone`, `url` and other text | `VARCHAR` | — |
| `boolean` | `BOOLEAN` | — |
| `int` / `long` | `INTEGER` / `BIGINT` | width |
| `double`, `currency`, `percent` | `DECIMAL(p,s)` of the field; `DOUBLE` when the field declares no precision | precision (a currency read as double loses cents) |
| `date` / `time` | `DATE` / `TIME` | date ≠ time |
| `datetime` | `TIMESTAMP WITH TIME ZONE` | the instant: the value carries an offset, and dropping it shifts a join with another source's local times silently |
| `address`, `location` (compound) | `JSON` | the structure |

A relationship path (`Account.Name`) loads as one column named by the path as written, with the type of the field at
its end. Aggregates: `COUNT` gives `BIGINT`, `SUM` keeps the field's scale with the precision widened, `AVG` gives
`DOUBLE`, `MIN`/`MAX` keep the field's type. A child-relationship subquery in the SELECT list returns a nested list per
row, not a table, and is refused before the query is sent.

### Open questions

- **A saved federated statement may carry values one extraction took from another's rows.** When the agent read an
  extraction's rows and wrote some of their values into a later extraction (`IN ('01','02')`), the saved statement
  keeps those values while the earlier extraction reads new data on every run, and a parameter changed on a call
  moves one piece but not the other. Nothing detects it today; whether to detect it at save, warn, or refuse is open.
- **The refusal boundary has never been measured.** FED-I10 asks for a boundary at *"the substrate's measured
  capacity, not an arbitrary small row count"*, and the current value did not come from such a measurement. Four
  things are missing together:
  - **the boundary is per extraction only; no guard on a workflow's total.** Three sources put three times the
    ceiling into one substrate instance, while the memory budget is one instance's and does not grow with sources.
  - **row *width* is not counted.** The boundary counts rows only; at the same row count a wide table is an order of
    magnitude heavier than a narrow one, so one wide table uses up the limit before several narrow ones.
  - **join intermediates have no boundary.** Loaded volume is bounded, but what a join produces grows regardless.
    Disk spill is the only cushion, and **its setup differs per deployment shape**: on in container deployments,
    needing separate settings when run on a host. The same query ends differently per deployment.
  - **concurrent federations are sized, not enforced.** The maximum concurrency is an input to the budget formula,
    but nothing holds it to that value.
  - one blocker is gone: load no longer lifts a slice whole into heap; streaming load (FED-I11.1) means
    raising the boundary no longer bursts the heap before the refusal check (major dialects only; others still
    buffer). **But raising the boundary before closing the four above turns refusals into OOM**, exactly the shape
    of FED-I10's incident.
  - ⚠️ what to decide is not *"how high is the boundary"* but **"what must be counted for the boundary to mean
    capacity"**. That row count is not enough as its proxy is all that is known.
  - this is also the engine reassessment criterion: ADR
    [0100](../adr/0100-federation-engine-gate-reassessed-after-blobstore-precedent.md) made the reassessment trigger
    the *measured refusal rate*, which cannot be evaluated until the above closes.
- **May the agent finish its answer with the query result of a refused load?** Over the budget only the load is
  refused and the query result returns (FED-I10, FED-C4). For a one-source query that result is the answer; in a
  multi-source assembly that extraction is material, unfinished without assembly. **Today the response does not say
  which**: it gives `load.loaded=false` and a sentence to narrow, and leaves the call to the agent.
  - ⚠️ what to decide is not *"how to word the refusal"* but **"does the system know whether this extraction was
    material or the answer"**. Load intent (FED-C4) already says *"a later statement will use this result"* and is a
    candidate axis, but whether carrying `load` means "an assembly follows" was never decided; the author being free
    to change plans is part of why that argument exists.
- **Unstable precision/scale reported for aggregate-made numeric columns.** A JDBC driver may report them unstably.
  Aggregates are measures and rarely join keys, so the key-fidelity risk is low. Whether to reinforce is decided once
  operating data settles.
- **A join goes silently to zero rows when sources use different code values for the same code name.** Source A
  holds an entity as `'004528'` and source B as `'090'`: **both load as codes** (reverse mapping runs once on the
  final result, so slices carry codes; FED-I7.1, CM-I7) and no row joins. The agent sees only semantic names, reads
  both as the same thing and expects a join.
  - **the system cannot align them.** No table maps one code system to the other, and Code Mapping is per column
    within one DB Source, so it cannot play that role.
  - so what to decide is not *"how to align"* but **"how to surface a silent zero rows"**. The self-correction FED-I3
    relies on does not run here: types and grammar are right, so the engine raises no error.
  - ⚠️ the diagnosis that writes this as *"code↔label join alignment"* is **wrong**.
- **Cross-source join knowledge is authored nowhere.** The agent judges the key joining two slices anew on every
  query: the system does not identify join keys (§2), and a Semantic Layer Join across sources is refused at save
  (`semantic_layer.md` §5: no engine attaches that fragment). So a fact like *"A's customer number and B's customer
  key are the same entity"* has no place for an operator to write it.
  - **people pay the repetition cost.** The same judgment is redone on every query, and when wrong it is quiet,
    since grammar and types are right; the open question above (same code name, different code values) is one
    branch of that symptom.
  - **but an authoring surface is a new axis.** A Semantic Layer Join is a fragment attached to one statement, so its
    container cannot be reused (across sources it has nowhere to attach), and Assembly SQL is written by the agent at
    query time, not authored. A new container also brings the duty to keep it current.
  - ⚠️ what to decide is not *"how to express it"* but **"is this knowledge authored, or each query's judgment"**. It
    meets head-on the decision of ADR [0089](../adr/0089-federated-query-agent-authored-per-source-extraction.md)
    that moved decomposition and assembly into agent authorship.
  - ADR [0101](../adr/0101-export-payload-declares-its-sources.md) §1.3 left this open; that ADR covers carrying
    joins that can be saved (within one source).

### Cross-reference

- `document.md`: a statement that calls a document function is expanded by the server, runs on DuckDB only and is never combined
  with a customer-DB table in one statement; the agent combines the results itself (DOC-C4).
- `nl2sql_runtime.md`: owns the seam that sends a question into the federation flow (FED-I13.2) instead of a single
  execution; this spec owns federation's execution semantics. In that flow the agent writes N extractions and 1
  assembly and the system only runs, loads and governs lifetime (FED-I13). The statement-sequence product (FED-I17)
  is a contract both share.
- `access_shaping.md`: owns the row-level rules; this spec only fixes where in the flow they apply (FED-I16).
- ADR 0005 owns the grounds of the engine and topology decision (DuckDB load, quvi-data JVM); ADR 0100 owns its
  reassessment conditions and the deployment-shape gate; ADR 0102 owns FED-I7's namespace separation (the derivation
  source, the semantic table name, is 0089 D3's); ADR 0111 owns taking the ceiling off the query and keeping it on load;
  ADR [0004](../adr/0004-vendor-neutral-db-portability.md): load being vendor-neutral row load is downstream of the
  DB portability decision.

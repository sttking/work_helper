# Code Mapping — Business Intent

> ID prefix: CM
> Related: ADR `0001` (SMQ deprecation) · ADR `0068` (application boundary, CM-I11) · ADR `fjeyzg` (no automatic
>   conversion; the agent writes code values, CM-I13) · ADR `0144` (the designated
>   person for runs nobody triggers, CM-I12) · ADR `8cdfr1` (authoring on the Version axis, observation shared,
>   CM-I1) · `sl_version.md` · `semantic_layer.md` · `nl2sql_runtime.md` · `federation.md`.

## 1. Purpose / Why

The built-in weakness of natural-language querying is that *what the user says* and *the code stored in the DB*
differ: the user says "카뱅", the code table holds "카카오뱅크 - 004528", and plain SQL cannot bridge that. The
traditional answer joins the code table every time, which makes SQL more complex and leaves the mismatch in place:
when the agent cannot match "카뱅" to the right row, the result is empty or wrong. quvi-data instead collects the code
tables' (name, code value) pairs in advance and puts them to two uses. **When a user names a value**, the agent
retrieves the closest registered names by similarity search (`RetrieveCodeMapping`), picks the one the question
means and writes its code value itself, so fewer joins are needed. **When a result carries codes**, the system labels
them with their registered names (reverse), so the person reads names. The system never rewrites a literal the agent
wrote (CM-I13): narrowing to candidates is the system's, deciding is the LLM's, as quvi-data's retrieval principle has it
(ADR `0159`). This spec settles the mechanism's data isolation, cache, retrieval, labeling and invariants.

## 2. Vocabulary

### States

| State | Meaning |
|---|---|
| manual | A (name, code value) pair a person registered. Lives on a Version (CM-I1). |
| auto | A (name, code value) pair collected by running a collection query. Shared by key (CM-I1). |
| active main | The Version the customer flow reads. Never edited directly (SV-I13). |
| writable branch | A Branch with no open Pull Request. The only place Code Mapping is edited (CM-C7). |
| frozen branch | A Branch with an open Pull Request (PR freeze). Edits are rejected. |
| inert | A Column Hint that resolves to no column; it labels nothing and does no harm (CM-I8). |
| collected / failed / not yet collected | The collection status of a collection key; the last run only (CM-I22). |

### Actions

| Action | Meaning |
|---|---|
| leave | Keep the original literal, cell or stored value unchanged. |
| delete | Remove rows from a Version. |
| retrieve | Rank registered names by similarity to a value the agent passes, as candidates (CM-C14). |
| label | Replace a code value cell of a result with its name (reverse). |
| retype | Set a labeled column's header type and display type to `VARCHAR`. |
| collect | Run a collection query under its Operator and replace the auto codes of its collection key. |
| fail | End a collection as failed, recorded in the collection status and history. |
| publish | Emit an invalidation event: Version change (one versionId) or Universe change. |
| evict | Clear one versionId's cache entry (surgical). |
| sweep | Clear the cache entries of every Version of one Universe. |
| build | Assemble a versionId's bundle or index into the cache on first use. |
| prewarm | Build at application start. |
| resolve | Fix the versionId a request works on. |
| write | Store rows on a Version: definitions or manual codes. |
| reject | Refuse a request with an explicit error, writing nothing. |
| skip | Leave one import item or row out, with a warning. |
| warn | Log WARN, or add an import warning, and go on. |
| shadow | At read time, hide a name's auto codes behind its manual codes (CM-A11). |
| return | Answer an agent tool call. |

### Other terms

- **Column Hint**: the unit key of a Code Mapping, equal to a DB column name. (SL semantic column FQNs were once allowed too;
  since the SMQ IR was retired only direct column matching remains, ADR `0001`.)
- **collection query**: the SELECT run on the external DB to collect auto codes.
- **Operator**: the person under whose authority the collection query runs, chosen when the statement is registered.
- **collection key**: (Universe, collection query, Operator), the owner of auto codes and collection status.
- **bundle**: the unit of Code Mapping one request uses: name map, reverse map and retriever index.
- **name map**: per mapped column, each registered name → its code values. The reverse map is derived from it, and
  `RetrieveCodeMapping` answers from it.
- **reverse**: code value → the user's label, applied per column to SQL results.
- **combined columns**: when a code value concatenates several columns, those columns in order (`table.column`
  list). Empty means the mapping's code is the value of its Column Hint column alone.
- **retriever**: similarity search that matches an utterance to the closest registered names, embedding- or
  text-similarity based (the choice: CM-A17). It narrows candidates for the agent; it never picks one.
- **site**: an AST-resolved position where a column is compared with a literal. Only `(column op literal)`
  predicates count, with op one of EQ / NEQ / LIKE / ILIKE / IN / NULLSAFE_EQ / NULLSAFE_NEQ (`IS NOT DISTINCT FROM` /
  `IS DISTINCT FROM`), in **every SELECT level** (outer, derived table, IN-subquery, scalar subquery, EXISTS, CTE,
  UNION/INTERSECT branch) and within it in WHERE, HAVING, JOIN ON, or the predicate of a searched CASE WHEN wherever
  that appears (projection, GROUP BY, ORDER BY, HAVING, JOIN ON). A parenthesized column (`(c) = 'X'`, as
  `EXPRESSION()` expands a value) is the same site as `c = 'X'`. NULL-safe ops are not folded into EQ/NEQ, or readers
  that read only the op lose the NULL handling. Code Mapping changes no site; the SQL analyzer extracts sites for the
  steps that act on condition values, such as mark encryption (SX-I1).

## 3. Invariants

#### CM-I1 · The authored part lives on the Version axis; what collection makes is shared
- **Applies to**: every piece of Code Mapping data
- **Rule**:
  - definitions (Column Hint, description, collection query, Operator, schedule) and manual codes have their own rows
    per Version, unique by (universe, version, Column Hint). They take the same path as other Semantic Layer data:
    active main is never edited directly, and branch edits reach main only through an approved Pull Request (SV-I13).
    Fork copies the rows; merge applies a per-mapping diff, never a wholesale overwrite; revert restores that point's
    definitions
  - auto codes and collection status are not on the axis. They belong to their collection key and Versions share
    them: Versions with the same query and Operator see the same auto codes, and a branch that changed the query
    collects under its own key
- **See**: CM-A9 (the failures this shape removes)
- **Why**: what people write has a canonical "who decided what, when, with what", so versions and approval mean
  something. What is collected is the customer DB's state at that moment, and its canonical copy is the customer DB.
  Code Mapping straddling the axis **halfway** lost data twice (CM-A9).

<!-- generated: spec-links — do not edit -->
- **Code**: `CodeAutoValueStore#fingerprint` · `CodeCollection` · `CodeMapping` · `CodeMappingVersionService`
- **Tests**: `CodeMappingServiceTest` · `CodeMappingVersionAxisTest`
<!-- /generated -->

#### CM-I2 · Every entry point that reads the Semantic Layer fixes its Version explicitly
- **When**: an entry point that reads the Semantic Layer is called
- **Rule**: it decides at call time which Version context it runs in and passes that versionId explicitly downstream.
  The customer flow means "current active main", but the caller applies that meaning itself: it resolves active main's
  versionId and passes it.
- **See**: CM-C5
- **Why**: a silent main fallback is a direct cause of production drift.

<!-- generated: spec-links — do not edit -->
- **Code**: `QuviRuntimeConfigurationProvider#buildConfiguration`
- **Tests**: `QuviRuntimeConfigurationProviderTest`
<!-- /generated -->

#### CM-I3 · Retrieval and reverse in one request come from one Version resolution
- **Applies to**: the Code Mapping `RetrieveCodeMapping` answers from and the one reverse labeling reads within one
  request
- **Rule**: both come from the same versionId resolution. A mix where one part comes from another Version is not
  allowed.
- **Why**: otherwise the code the agent picked from the candidates and the label reverse shows for it disagree, a
  silent consistency bug.

<!-- generated: spec-links — do not edit -->
- **Code**: `SemanticSqlGateway#resolveVersionId`
- **Tests**: `ReportRelabelVersionTest`
<!-- /generated -->

#### CM-I4 · The cache has one layout, keyed by versionId
- **Applies to**: the Code Mapping cache
- **Rule**: one entry per versionId, holding that Version's mappings and manual codes merged with the shared auto
  codes. An entry lives at most a fixed lifetime (60 s) on each instance; the first lookup after it builds the entry
  again from the DB (CM-A8).
- **Why**: definitions differ per Version, and the name map's key is not the Column Hint but **the canonical column
  that Version's Semantic Layer resolves** (CM-I8). Auto codes are shared, so collection invalidates per Universe
  (CM-I5). That looks inconsistent with a versionId key, and it is intended.

<!-- generated: spec-links — do not edit -->
- **Code**: `CodeAutoValueStore#effectiveValues` · `CodeMappingService` · `CodeMappingService#loadCodeMappingsByVersion`
- **Tests**: `CodeMappingServiceTest`
<!-- /generated -->

#### CM-I5 · Invalidation is published in the unit of the data that changed
- **When**: Code Mapping data, or the Semantic Layer it resolves through, changes
- **Evaluation**: first matching row, top to bottom

| # | Condition | publish |
|---|---|---|
| 1 | auto-collection (DB scan) | Universe change |
| 2 | manual code create, update or delete (single, bulk, API) | Version change of that mapping's Version |
| 3 | mapping create, update or delete | Version change; creation publishes even with zero values, because the name map keys a value-less mapping's Column Hint too |
| 4 | Code Mapping JSON import that actually applied an add, update or delete | Version change of the target branch |
| 5 | merge or partial merge | Version change of the old main Version (memory hygiene: the new main has no entry yet); and, if Code Mapping items were applied, of the Version they were applied to |
| 6 | rebase, or discarding a branch's changes, that applies Code Mapping items | Version change of the Version they were applied to |
| 7 | main revert | Universe change: it swaps active main whole |
| 8 | Version delete | Version change of that Version |
| 9 | a semantic table or semantic column is created, updated or deleted | Version change of that Version: the name map keys the canonical column that Version's Semantic Layer resolves (CM-I8), so which mapping is live follows it |
| 10 | otherwise | none: the rows above cover every path that changes Code Mapping data or the Semantic Layer it resolves through (CM-A8) |

- **Also**: the unit follows whose data changed. Definitions and manual codes belong to one Version, so they publish
  a Version change (evict). Auto codes are shared by Versions, so they publish a Universe change (sweep). The data
  changer publishes per this table; the listener invalidates by unit alone and needs no knowledge of what changed.
  Nothing touches the cache directly.
- **See**: CM-I16 (timing) · CM-C4 (evict and sweep)
- **Why**: separating trigger and cache by events keeps coupling from exploding as triggers grow. Sweeping a
  definition change discards other Versions' entries for no reason; narrowing a collection to one Version leaves other
  Versions that use the same query holding old auto codes.

<!-- generated: spec-links — do not edit -->
- **Code**: `CodeMappingCollectionService#collect` · `CodeMappingCrudService` · `CodeMappingVersionService#applyDiff` · `SemanticLayerService` · `SlMergeService#revertMain`
- **Tests**: `CodeMappingCollectionServiceTest` · `CodeMappingCrudServiceTest` · `SemanticLayerEditPublishesVersionChangeTest`
<!-- /generated -->

#### CM-I16 · Invalidation runs after commit and is never silently dropped
- **When**: an invalidation event is published
- **Rule**:
  - the cache is swept **after commit**
  - a publish outside a transaction still invalidates (fallback: run immediately)
  - an invalidation failure is swallowed and logged
- **Why**: clearing before commit lets another transaction's lazy build re-read the unchanged data between clearing
  and commit, and since no further event comes, the entry stays **stale** until its lifetime runs out (CM-I4), on the
  very instance whose user just made the change. A dropped event means "published, cache unchanged". Throwing after
  commit cannot roll back; it only hands the caller an error while the cache stays stale.

<!-- generated: spec-links — do not edit -->
- **Code**: `CodeMappingService#clearCacheByUniverse` · `CodeMappingService#loadRetrieverByVersion` · `SemanticCacheInvalidator`
- **Tests**: `SemanticCacheInvalidatorTest`
<!-- /generated -->

#### CM-I18 · Site numbering is deterministic per input
- **Applies to**: the site numbers of one statement
- **Rule**: sites are numbered from 0 in AST walk order, identically for the same input (SQL, manifest, rewrite on).
  A step that extracts sites and then rewrites their literals (mark encryption, SX-I1) uses *the same deterministic
  walk* for both, so the numbers line up. The walk order itself (which clause first) is an implementation detail, not
  an invariant; it only has to be stable for the same input.
- **Why**: the rewriting call addresses sites by the numbers the extraction call produced.

<!-- generated: spec-links — do not edit -->
- **Code**: `ComparisonSites#apply` · `ComparisonSites#extract` · `SqlAnalyzer#analyze`
- **Tests**: `ComparisonSitesTest` · `ParenthesizedSelectTraceTest`
<!-- /generated -->

#### CM-I7 · Reverse columns are decided by the result's columns
- **When**: the result of an executed SQL is post-processed
- **If all**:
  - the result column resolves to a semantic column or physical column that has a Code Mapping. **When the SQL analyzer traces the
    column to its source, that source decides** (a header renamed to another mapped column's name takes the
    source's labels, or none); only an untraced column resolves by its name. Parentheses change no source: `(c)`
    and `(CASE … END)` trace like `c` and `CASE … END`, which matters because `EXPRESSION()` expands a value
    wrapped in parentheses (SL-I25)
  - a searched CASE, which the trace cannot follow, is **inferred, for reverse labeling only**: it is a column when
    every THEN and ELSE branch is a constant or traces to that one column. Otherwise it stays untraced. **A constant
    result column (`'00001' AS cd`) is never inferred**, whatever the WHERE or ON pins to that constant
  - the statement has no set operation (`UNION`, `INTERSECT`, `EXCEPT` **or** `MINUS`, in any SELECT level). The same
    statement test decides masking (DM-I5): a set operation takes its headers from the first branch and its values from
    every branch, so no result column of it is a column of one mapping, traced or by name
- **Then**: label its cells. A cell matches only when its trimmed value equals a code exactly. **A numeric cell is read as
  its number in plain notation without trailing zeros** (`1E+1`, which Oracle returns for the code `10`, is `10`)
- **Otherwise**: leave the column
- **Also**: **the code values the WHERE clause compares never narrow the reverse matching space.** The space is
  always every registered mapped column; the result columns only decide which of them are present.
- **See**: CM-I19 (federation) · CM-I15 (combined columns) · CM-C15 · DM-I5
- **Why**: reverse labeling has to know whether "the column shown to the user" is a mapped column. With raw SQL the
  agent writes its SQL without an IR, so no layer accumulates "which Column Hints applied"; the result columns
  themselves decide. Narrowing would make "the more code conditions in WHERE, the more of the result's other mapped
  columns drop out of reverse", although the SELECT list does not depend on the WHERE clause. (Regression: an
  implementation used the Column Hints its WHERE conditions matched as the space and did exactly this.) The inference exists
  because the same value written as a column or as a CASE over that column otherwise gets a name in one shape and
  stays a code in another, and Eval scoring then splits gold from pred. It is evidence, not lineage, so
  masking, Column Label and federation lineage never read it. A constant has no lineage at all: the WHERE clause
  setting a column equal to the same value shows only that the values coincide, not that the result column means
  that column (`SELECT 1 AS flag … WHERE level = 1`), and a wrong label is worse than a code left as it is. The first
  branch's dictionary read over a later branch turns a code the two share into another name and leaves a code only
  the later branch has as it is, so a set operation gets no labels at all.

<!-- generated: spec-links — do not edit -->
- **Code**: `CodeMappingKeyResolver#resolve` · `CodeMappingLoader#applyCodeMapping` · `CodeMappingService#codeKey` · `ReverseCodeMappingApplier#newBatchMapper` · `SelectAliasTrace#extractCodeValueTrace`
- **Tests**: `CodeMappingKeyResolverTest` · `CodeMappingLoaderTest` · `FederationAssemblyReverseCodeMappingTest` · `ParenthesizedSelectTraceTest` · `ReverseCodeMappingApplierTest` · `ReverseCodeMappingSetOperationTest` · `SelectCodeValueTraceTest`
<!-- /generated -->

#### CM-I19 · With several statements, reverse resolution takes one more hop
- **When**: a federation result is labeled (one Assembly SQL over N extractions)
- **Rule**:
  - the final columns are the Assembly SQL's, so they resolve as `result column → loaded column → physical column`. The
    second hop is the column lineage recorded at load time (FED-I7.1). Value-changing expressions (aggregate, window,
    CASE) have no lineage and are not reverse targets, because their values are not codes. This holds in the Assembly
    SQL too: such a final column is not looked up by its header name either. A searched CASE that CM-I7 infers as one
    column stays that column
  - both hops use the same tool, the SQL analyzer's alias trace
  - when the Assembly SQL pins which loaded table a column comes from, only that table's lineage is read, so loaded
    columns of the same name from different origins are told apart
  - combined columns (CM-I15) take the same hop. The lineage records the loaded column's real table, the pieces the
    Extraction SQL concatenated, and the column pairs the Extraction SQL equated. The Assembly SQL's pieces (loaded
    columns) become physical `table.column` through it and are then judged as in a single statement. If any piece
    does not map to a physical column, nothing is labeled
- **Why**: the Assembly SQL knows only the loaded columns; the lineage carries the rest of the way.

<!-- generated: spec-links — do not edit -->
- **Code**: `CodeMappingKeyResolver#resolve` · `LoadLineageRegistry#originOf` · `LoadLineageRegistry#toPhysical`
- **Tests**: `CodeMappingLineageHopTest` · `CodeMappingSingleStatementParityTest` · `FederationAssemblyReverseCodeMappingTest`
<!-- /generated -->

#### CM-I8 · The Column Hint anchors on one DB column, by exact match
- **When**: a Column Hint is resolved to a column
- **If all**:
  - it equals **exactly** a column mapped by an active semantic column of the Semantic Layer of decide: the Version in use /
    active main
- **Then**: retrieve and label against that column; nothing else anchors the mapping
- **Otherwise**: the Column Hint is inert: it labels no column and causes no mis-mapping. Its registration is not
  rejected; admin CRUD is not coupled to the Semantic Layer's state, so registering ahead and Branch timing work
- **Also**: no heuristic fallback such as semantic-column-FQN substring exists. A mapping with combined columns leaves this
  single-column anchor; its anchor is the combined columns (CM-I15).
- **Why**: column-anchored exact matching is deterministic. The FQN substring heuristic went with the semantic column
  FQN concept in the SMQ era. Hard-rejecting unresolvable Column Hints at registration is a *product/UX choice*, not an
  invariant, because inert hints affect neither determinism nor accuracy; the soft guard at input is suggesting
  the Semantic Layer's active columns, and whether to surface dead mappings to admins is a UX matter.

<!-- generated: spec-links — do not edit -->
- **Code**: `CodeMappingService#loadCodeMappingsByVersion` · `ColumnHintResolver#buildAnchorColumns` · `ColumnHintResolver#resolveColumnHintsToColumns`
- **Tests**: `CodeMappingServiceTest` · `ColumnHintResolverTest`
<!-- /generated -->

#### CM-I9 · The similarity index follows the cache
- **Applies to**: the retriever index
- **Rule**: it is built and cached in the cache's layout (versionId key) and invalidated by the events of CM-I5. Only
  one source (quvi-data's retriever) manages it; callers never build their own.
- **Why**: building an index is costly.

<!-- generated: spec-links — do not edit -->
- **Code**: `CodeMappingService#clearCache` · `CodeMappingService#loadRetrieverByVersion` · `SemanticCacheInvalidator`
- **Tests**: `CodeMappingRetrieverInvalidationTest`
<!-- /generated -->

#### CM-I10 · A labeled column is retyped as text
- **When**: reverse labeling hits at least one cell of a result column
- **If all**:
  - the column was labeled, fully **or** partly (some rows hit)
- **Then**: retype the whole column, header type and display type, to `VARCHAR`
- **Otherwise**: leave the types
- **Why**: a code became a label string, so the declared type (e.g. `BIGINT`) no longer represents the value; partial
  hits are retyped too, against misclassifying mixed numeric/text columns. Reverse runs only after every SQL execution,
  so codes in DuckDB loads and federation stay clean and only the result header is corrected. Without the display type
  the consumer (chart) takes the label column for a metric axis and silently renders 0. This agrees with ADR `0046`
  decision C (the carrier header records the source type faithfully): after reverse the column's source value is text.

<!-- generated: spec-links — do not edit -->
- **Code**: `FederationQueryExecutor` · `ReverseCodeMappingApplier#retypeVarchar`
- **Tests**: `AgentSqlLabeledColumnTypeTest`
<!-- /generated -->

#### CM-I11 · Code Mapping is a property of main DB columns
- **Applies to**: every execution path. A Column Hint is a main DB physical column registered on a Semantic Layer
  Version (CM-I8); a column that is not a main DB column is **not** its target even when names coincide, since nothing
  says its values are codes. Where labeling applies derives from this one sentence, never per path
- **Evaluation**: first matching row, top to bottom

| # | Condition | label |
|---|---|---|
| 1 | main DB (JDBC, streaming): all main columns | yes |
| 2 | federation: main ⋈ main | yes |
| 3 | a statement that calls a document function (expanded by the server, DuckDB only, DOC-C4): no main column | no |
| 4 | catalog query: no main column | no |
| 5 | report: same data as chat | yes, for MAIN_DB and FEDERATE |
| 6 | report edit read: a write surface (CM-A5) | no |
| 7 | Eval Gold | yes |
| 8 | otherwise | yes when the result can carry a main DB column |

- **Also**: the agent writes the code values it found with `RetrieveCodeMapping` directly in extraction and assembly
  alike (CM-I13). Document-function and catalog paths are unlabeled not by omission: **their results cannot carry a
  main DB column**.
- **Why**: if reverse differed by path, the same question would answer `영업1팀` from one source and `1` through
  federation.

<!-- generated: spec-links — do not edit -->
- **Code**: `DbBrowseService#query` · `FederationQueryExecutor#executeShapedStreaming` · `SemanticSqlGateway#rewrite`
- **Tests**: `DbBrowseEditorNameResolutionTest` · `FederationAssemblyReverseCodeMappingTest`
<!-- /generated -->

#### CM-I12 · A collection runs under its Operator
- **When**: a collection query runs
- **If all**:
  - its Operator is still valid
- **Then**: collect with that Operator's authority
- **Otherwise**: fail; the failure stays in the collection status. Never run under another identity instead
- **Also**: no collection query exists without an Operator. **The statement does not go through name expansion**: an
  admin wrote it by hand with physical table names, and the Semantic Layer's expansion would make those names point
  at other tables. Not passing access shaping (the authority axis) and not passing expansion (the name axis) are two
  separate facts, and both hold. **Which source it runs on is derived from the tables it reads**, as for a Gold
  (SX-I11), so a Universe holding several DB sources does not stop a collection; a query that spans sources is split
  and each piece runs under the same Operator. **The query and its Operator move between Versions as one
  unit**: a merge or rebase that takes a side's query takes that side's Operator with it, an Operator change alone is
  carried only onto the same query, and while the two sides' queries differ the Operator is never asked for (SV-C5).
- **Why**: a collection query returns no rows to a person, so it skips access shaping, but that does not mean it runs
  *with no authority*; it runs with some. With an empty identity, the deployment decides what the statement can read
  apart from us and has to follow by hand each time collection targets grow. With an Operator, **what collection can
  read is a subset of what that person can already read**, so registering never widens access to the customer DB. The
  Operator is taken with the statement because its author is the only one who knows what it reads. A lapsed Operator
  is not replaced because that would again run under an identity nobody chose.

<!-- generated: spec-links — do not edit -->
- **Code**: `CodeMappingCollectionService#collect` · `DesignatedOperator#rejectionFor` · `PhysicalSqlGateway#unshaped` · `StatementSourcePlanner#plan`
- **Tests**: `CodeMappingCollectionServiceTest` · `CodeMappingCrudServiceTest` · `CodeMappingPortabilityTest` · `CodeMappingVersionAxisTest` · `DesignatedOperatorTest`
<!-- /generated -->

#### CM-I13 · The system never converts a literal; the agent gets candidates and writes the code
- **Applies to**: every execution path: `ExecuteSql` on every Node (query agent, the operator tools, the MCP data plane), the DB
  browser's SQL editor, Eval Gold execution and its run checks, stored re-runs
- **Rule**:
  - every literal runs exactly as written. No step replaces a natural-language value with a code value, expands a
    `LIKE` pattern into codes, or tells the person how a value was read; there is no switch that turns such a step on
  - an agent that compares a coded column with a value the user named calls `RetrieveCodeMapping`, picks the candidate
    the question means and writes that candidate's code value in the SQL. When no candidate fits, it says so or asks;
    it does not write a guessed code
- **Also**: `RetrieveCodeMapping` returns the mappings as registered (the Version is the agent's) and, for each top
  similarity candidate, **every code of that name** with the mapping's description. It never settles on one and
  carries no score to settle by (CM-C14). Reverse (CM-I7) is unaffected: result codes are still shown as names.
- **Why**: retrieval with the agent picking costs almost nothing extra and is far more accurate than a lexical top-1
  written into the SQL by the system. Automatic conversion failed silently: a similarity top-1 that is not what the
  user meant swapped the target, and the statement ran and answered about something else (a user-named value absent
  from the column was rewritten to a different code and executed). Combined codes that need several columns and
  names with many codes could not be solved there at all. The principle that retrieval narrows and the LLM above
  decides (`semantic_layer_retrieval.md`) now holds here without exception. (Previously the system converted literals
  at comparison sites, with a per-Node switch to turn it off; ADR `fjeyzg`.)

<!-- generated: spec-links — do not edit -->
- **Code**: `DbBrowseService#query` · `EvalComparisonJudge#goldRequest` · `ExecuteSqlHandler` · `RetrieveCodeMappingHandler`
- **Tests**: none
<!-- /generated -->

#### CM-I14 · Collection runs on its schedule, and the schedule is part of the definition
- **Applies to**: a mapping with a collection query
- **Rule**:
  - it has a collection schedule (`schedule`): `manual` (only when a person runs it) or one cron
  - the screen keeps a stored cron as written: a value its choices cannot write back letter for letter (a day 29–31,
    an interval outside 1–23 hours, a zero-padded number) opens as a custom cron, so saving another field never
    changes the schedule
  - the schedule is authored with the query and Operator, so it lives on the Version axis (CM-I1). **Automatic
    collection runs only active main's schedules**; a schedule changed on a branch runs after merge
  - the next run is **the first scheduled time after the last collection** (manual ones included). A mapping never
    collected runs once at the next tick after its schedule is on. Missed runs are not caught up
  - automatic collection takes the path a manual one does (Operator authority, the same failure record). With an
    invalid Operator it fails and runs again at the next time
- **See**: CM-I21 (one run at a time) · CM-I22 (history)
- **Why**: collected values are the customer DB's state at that moment and go stale when the code table changes. A
  cron kept outside the definition would leave "when is this dictionary refreshed" neither decided nor visible to the person
  who wrote the mapping. Running branch schedules would run one collection as many times as there are branches.
  Collection keeps only "the state now", so many catch-up runs equal the last one. A cron can also arrive by a typed
  cron, an import or an operator tool; a screen that rewrote it into its own range would move a day-31 run to day 28 on a save
  that touched only the Operator.

<!-- generated: spec-links — do not edit -->
- **Code**: `CodeMappingAutoCollector` · `CodeMappingVersionService` · `CollectionSchedule#nextAfter`
- **Tests**: `CodeMappingAutoCollectorTest` · `CodeMappingCrudServiceTest` · `CodeMappingReadHandlerTest` · `CollectionScheduleTest`
<!-- /generated -->

#### CM-I21 · One run happens once, across instances and across mappings
- **Applies to**: a scheduled collection run
- **Rule**:
  - across instances a run is claimed by a conditional UPDATE that moves the collection key's last-collection time;
    of two that saw the same time, only one claims it
  - when several mappings share one collection key, it runs once: collection belongs to (query, Operator)
- **Why**: two concurrent runs interleave two transactions that delete and refill the same auto codes and can leave
  two sets. No new lock row is needed; the collection row itself is the run's slot.

<!-- generated: spec-links — do not edit -->
- **Code**: `CodeCollectionRepository#claimAfter` · `CodeCollectionRepository#claimFirst` · `CodeMappingAutoCollector#runIfDue`
- **Tests**: `CodeCollectionClaimTest` · `CodeMappingAutoCollectorTest`
<!-- /generated -->

#### CM-I22 · Collection keeps a short history
- **Applies to**: every collection, manual or automatic
- **Rule**: the last few runs are kept: when, who or automatic, result, count, reason.
- **Why**: the collection status holds only the last run, so it cannot answer "did automatic collection run last
  night, and why did it fail".

<!-- generated: spec-links — do not edit -->
- **Code**: `CodeCollectionLog#append` · `CodeMappingCollectionService#collect` · `CodeMappingStatusService#updateCollectionStatus`
- **Tests**: none
<!-- /generated -->

#### CM-I15 · A combined mapping labels only a concatenation of its columns in order
- **When**: a result column is a concatenation (`||`, `+`, `CONCAT`) and a mapping has combined columns. The SQL
  analyzer traces its source columns in order (string literals in between are not pieces); each piece must equal the
  registered `table.column` or have **evidence of equal value**: a `column = column` in that SQL's ON or WHERE joined
  only by `AND`, or a column pair that Version's Semantic Layer Join equates
- **Evaluation**: first matching row, top to bottom

| # | Condition | label |
|---|---|---|
| 1 | a piece has no evidence, including a column whose ownership cannot be determined | no: leave the codes |
| 2 | a value-changing expression is involved (`RIGHT('00'+x, 2)`), also inside a cast, a derived table, a CTE or the Extraction SQL that loaded the piece | no: leave the codes |
| 3 | two or more mappings match | no: leave the codes |
| 4 | otherwise | yes, by the cell rule of CM-I7 |

- **Also**:
  - **a combined mapping's dictionary never serves a single-column position**: it is excluded from reverse
    single-column matching
  - **a `CONCAT` of several columns is no single column's value** and is not traced back to its first column. One
    column with an empty string appended (`CONCAT(col, '')`, `col + ''`) is that column
  - the Column Hint stays the unique key within the Version (CM-I1) and need not be one of the pieces; use a name
    that overlaps no piece, so the piece column can have its own single mapping
  - the Semantic Layer's Join pairs are read only when the SQL's ON or WHERE could not link some column (CM-C15)
- **Why**: if the agent turned combined codes into names inside the SQL (`CASE WHEN …`), only the codes it fetched
  beforehand would change and the rest would silently stay codes; reverse must be done by the system, applying one
  dictionary to every row. Order and ownership are checked so that unrelated columns whose concatenation happens to
  equal a key get no wrong name. No separator is taken, because cells are matched as they are and any separator is
  already in the value. Columns of different tables count as the same piece because SQL using an account's branch code
  in the branch table's branch-code position is common; which column should have been used is a question of whether
  the SQL fits the question, and reverse answers only "what is this value". A single-column use of the dictionary
  would attach a wrong name to a key that happens to overlap.

<!-- generated: spec-links — do not edit -->
- **Code**: `CodeMappingService#loadCombinedByVersion` · `CombinedColumnMatcher` · `ReverseCodeMappingApplier` · `SelectAliasTrace#extractColumnEqualities`
- **Tests**: `FederationAssemblyReverseCodeMappingTest` · `ReverseCombinedCodeMappingTest`
<!-- /generated -->

## 4. Contracts

#### CM-C1 · Bundle assembly and mapping lookup take a versionId, and only it decides the Version
- **Applies to**: bundle assembly and mapping lookup
- **Rule**: a versionId is required. The bundle returned is an immutable view of that Version's mappings (cache hit)
  plus the retriever. A null or default is resolved by the caller to a versionId beforehand. The requester's identity
  takes no part in resolving the Version.
- **Why**: CM-I2: no silent fallback.

<!-- generated: spec-links — do not edit -->
- **Code**: `CodeMappingLoader#loadCodeMapping` · `CodeMappingService#loadCodeMappingsByVersion` · `CodeMappingService#loadRetrieverByVersion`
- **Tests**: `AgentSqlAssemblyResolvesVersionTest` · `CodeMappingLoaderTest` · `CodeMappingServiceTest` · `MissingMainVersionIsAnExplicitErrorTest` · `ReverseCodeMappingApplierTest`
<!-- /generated -->

#### CM-C2 · A collection result is read as two columns
- **When**: a collection query returns
- **If all**:
  - the result has a `name` **and** a `code_value` column (case-insensitive)
- **Then**: collect from those two columns. A numeric `code_value` is stored as CM-I7 reads a numeric cell, so a collected
  code and the cell that carries it are the same text. A name is normalized as CM-C9 does and a row whose name is then
  empty is skipped, as a NULL name or code is; a text code is only trimmed, and an empty one is kept
- **Otherwise**: fail, and leave the existing auto codes
- **Why**: folding it into "0 rows collected, success" would make a query with wrong column names look successful
  while emptying the dictionary every run.

<!-- generated: spec-links — do not edit -->
- **Code**: `CodeMappingCollectionService#collect` · `CodeMappingCollectionService#executeCollectionQuery` · `CodeMappingService#codeKey`
- **Tests**: `CodeMappingCollectionServiceTest`
<!-- /generated -->

#### CM-C3 · Collection preview writes nothing
- **Applies to**: `POST /semantic-layer/code-mappings/collection-preview`, run before saving
- **Rule**: it writes nothing and passes the same gates as collection (who may run it, CM-A12 row 2; one read-only
  statement, the Operator check, source derivation). It returns only the first rows of the two collected columns, the
  total row count and any missing column.
- **Also**: the agent runs the same preview, and the next runs of a collection schedule, with `EditCodeMappings` op `test`:
  at once, with no card and no Branch, writing nothing, and for the collection query only for a Maintainer.
- **Why**: auto codes are visible to people anyway, so the preview shows no more than that. It is
  held to the Maintainer like Collect because it runs a statement nobody has reviewed yet under its Operator's
  authority against the customer DB.

<!-- generated: spec-links — do not edit -->
- **Code**: `CodeMappingCollectionService#preview` · `CodeMappingCollectionService#runCollectionQuery` · `CodeMappingController#collectionPreview` · `CodeMappingTests` · `CollectionPreviewDto` · `PhysicalSqlGateway#unshaped`
- **Tests**: `CodeMappingRoleGateTest` · `EditCodeMappingsPreviewTest`
<!-- /generated -->

#### CM-C4 · Two invalidation grains
- **Applies to**: cache invalidation
- **Rule**: evict clears one versionId's entry and is the path for definition and manual code changes; sweep clears
  every Version of one Universe and is the path for auto code changes (collection). Which one runs follows CM-I5.
- **Why**: definitions are a Version's, auto codes are shared (CM-I1).

<!-- generated: spec-links — do not edit -->
- **Code**: `CodeMappingService#clearCache` · `CodeMappingService#clearCacheByUniverse` · `SemanticCacheInvalidator`
- **Tests**: `CodeMappingServiceTest`
<!-- /generated -->

#### CM-C5 · The customer entry point resolves active main or refuses
- **When**: a request that reads the Semantic Layer enters by the customer flow, possibly without a versionId
- **If all**:
  - the Universe has an active main Version
- **Then**: resolve its versionId explicitly and pass it downstream
- **Otherwise**: reject with an explicit error, never a silent empty result
- **Why**: CM-I2.

<!-- generated: spec-links — do not edit -->
- **Code**: `QuviRuntimeConfigurationProvider#buildConfiguration`
- **Tests**: `QuviRuntimeConfigurationProviderTest`
<!-- /generated -->

#### CM-C6 · The admin entry points' coordinate is a versionId
- **When**: an admin request on Code Mapping enters
- **Evaluation**: first matching row, top to bottom

| # | Condition | resolve |
|---|---|---|
| 1 | the request is addressed by a mapping id or value id | the Version **that row** belongs to, not the request's |
| 2 | list or export without a versionId | the active main of the requester's Universe |
| 3 | create or JSON import without a versionId | active main, like other version-bound writes, so the write gate rejects it (CM-C7); the entry point never picks a branch |
| 4 | otherwise | the versionId given |

- **Also**: the service has no silent fallback. A search test runs in that mapping's Version, so the Semantic Layer that turns the Column Hint into
  a canonical column (CM-I8) is that Version's too.
- **Why**: handing a request without a coordinate to the service unresolved fails the request with 400.

<!-- generated: spec-links — do not edit -->
- **Code**: `CodeMappingController#readVersion` · `CodeMappingController#searchTest` · `CodeMappingController#writeVersion` · `ContextVersionResolver#resolve`
- **Tests**: `CodeMappingCoordinateResolutionTest` · `CodeMappingSearchTestVersionTest`
<!-- /generated -->

#### CM-C7 · Editing is for Semantic Layer Editors on a writable branch
- **Applies to**: mapping create, update and delete, manual code CRUD and JSON import
- **Evaluation**: first matching row, top to bottom

| # | Condition | write |
|---|---|---|
| 1 | the target is active main | no: reject (SV-I13) |
| 2 | the target is a frozen branch | no: reject (PR freeze) |
| 3 | the person is not a Semantic Layer Editor | no: reject |
| 4 | otherwise | yes |

- **Also**: on main a person can still start an edit and the console forks at save (SV-C16), but quvi-data is what blocks. Auto-collection is
  not an edit and does not pass this gate (CM-A12). Reading Code Mapping is open to operators (Universe Admin, System
  Admin), to Semantic Layer Editors, Approvers and Maintainers, and to Auditor (reads only); no operator role is needed to edit.
  The operator tools are the main door (UX-I20): they add, change and delete a mapping and add and remove manual codes on the
  conversation's Branch, naming the mapping by its Column Hint, through the same service as a person's edit, so
  this gate rejects them alike. A collection query written through the operator tools takes the person in the conversation as its
  Operator.
- **Why**: Code Mapping's authored part takes the Semantic Layer's path (CM-I1), so it opens to the same people as the
  Semantic Layer and is reviewed the same way, by Pull Request.

<!-- generated: spec-links — do not edit -->
- **Code**: `CodeMappingCrudService#requireWritableMapping` · `CodeMappingPortabilityService#importJson` · `VersionWriteGuard#rejectIfNotWritable` · `VersionWriteGuard#requireEditor`
- **Tests**: `CodeMappingCardHandlerTest` · `CodeMappingCrudServiceTest` · `CodeMappingEditsTakeTheScreensPathTest` · `CodeMappingRoleGateTest` · `CodeMappingVersionAxisTest`
<!-- /generated -->

#### CM-C8 · (universe, version, Column Hint) is unique, and the application decides it
- **Applies to**: registering or updating a mapping
- **Rule**: one Version cannot hold the same Column Hint twice. The application judges it; the DB unique constraint is
  the last net, and a deployment with constraints off (`LIQUIBASE_CONTEXTS=no-fk`) has nothing else. A mapping lives
  in its Version's Universe and never moves to another Universe.
- **Also**: an update is partial — a field sent as null keeps its value, and an empty description or combined columns
  clears it (combined columns back to a single column, CM-I15). The console's edit form sends an emptied field as the
  empty string, never as null.
- **Why**: the Column Hint is the name map and reverse map key. With duplicate rows, lookup order picks the winner and
  the same data is labeled differently.

<!-- generated: spec-links — do not edit -->
- **Code**: `CodeMappingCrudService#createMapping` · `CodeMappingCrudService#rejectUniverseMove` · `CodeMappingCrudService#requireColumnHintUnused` · `CodeMappingCrudService#updateMapping`
- **Tests**: `CodeMappingCrudServiceTest`
<!-- /generated -->

#### CM-C9 · Manual writes pass one validation, all or nothing
- **Applies to**: every manual write path (console CSV, per-row edit, API): single create, bulk create and single
  update alike. Values are normalized first, which corrects and never rejects: zero-width characters (U+200B–U+200D,
  U+FEFF) removed, NBSP → space, trim. An update excludes its own row from conflicts
- **Evaluation**: first matching row, top to bottom, judged **before saving** over every row of the request

| # | Condition | write |
|---|---|---|
| 1 | a row lacks a name or code, exceeds the column width in either (500 UTF-8 bytes — Oracle measures it in bytes), or holds a control character | no: reject the request |
| 2 | the request has more than 2000 rows | no: reject the request |
| 3 | identical rows repeat in the request | no: reject the request |
| 4 | a row's name and code equal an existing manual row of the mapping | no: reject the request |
| 5 | a name carries different codes, within the request **or** against the mapping's existing manual rows, and the request does not declare that it intends this | no: reject the request |
| 6 | otherwise | yes, every row |

- **Also**: an auto code with the same name is no conflict; it is not deleted, and manual shadows it at read time
  (CM-A11). Version copies by fork, merge and revert are outside this contract: they move already-validated data
  between Versions.
- **Why**: validating create but not update would leave a backdoor; excluding the row itself lets a normal code-only
  update pass. Invisible characters that break exact code matching would let saving succeed and lookups return 0 rows
  with no visible cause; reverse looks up trimmed values, so stored spaces mismatch forever. 2000 rows bounds memory
  and timeout of one transaction. Partial success would pile already-saved rows up as duplicates when the person fixes
  the input and uploads again.

<!-- generated: spec-links — do not edit -->
- **Code**: `CodeMappingController#bulkCreateValues` · `CodeMappingCrudService#bulkCreateValues` · `CodeMappingCrudService#rejectExistingConflicts` · `CodeValueValidator#validateAndNormalize`
- **Tests**: `CodeMappingCrudServiceTest` · `CodeValueValidatorTest`
<!-- /generated -->

#### CM-C10 · A selective delete removes only values of the target mapping
- **When**: a delete request carries value ids for a mapping
- **If all**:
  - **every** value id belongs to the target mapping
- **Then**: delete them
- **Otherwise**: reject; delete nothing
- **Why**: invalidation is published for the Version of the request's mappingId. Mixed-in values of another mapping
  would leave the cache of the Version they belong to, and deleted codes would keep matching. A "selective update"
  implemented as delete → insert passes here too, so refusing first closes the window where values vanish because the
  insert failed after the delete.

<!-- generated: spec-links — do not edit -->
- **Code**: `CodeMappingCrudService#bulkDeleteValues` · `CodeMappingCrudService#findByIds`
- **Tests**: `CodeMappingCrudServiceTest`
<!-- /generated -->

#### CM-C11 · Lookups that carry a list are chunked
- **Applies to**: every lookup that sends a list of ids or names
- **Rule**: lists are sent in chunks of at most 500. This includes the name lookup that create and update use for
  conflicts, which hits the limit first since a request holds up to 2000 rows, and deletes of thousands of values
  at once.
- **Why**: Oracle limits an IN expression to 1000 items.

<!-- generated: spec-links — do not edit -->
- **Code**: `CodeAutoValueStore` · `CodeMappingCrudService#findByNames` · `CodeMappingVersionService` · `InListChunks`
- **Tests**: `CodeMappingCrudServiceTest` · `ColumnHintResolverLargeVersionTest`
<!-- /generated -->

#### CM-C12 · A single-row edit is one request; a CSV bulk replace is two
- **Applies to**: manual value edits
- **Rule**: editing one row is one update call, so no midway failure loses values. Replacing many rows by CSV is two
  calls (bulk delete, then bulk create) and is not atomic; there is no single-transaction replace endpoint.
- **Why**: only the one-call path has no window in which a midway failure loses values.

<!-- generated: spec-links — do not edit -->
- **Code**: `CodeMappingController#bulkDeleteValues` · `CodeMappingController#updateValue` · `CodeMappingCrudService#updateValue`
- **Tests**: none
<!-- /generated -->

#### CM-C13 · Gold takes the agent's name resolution, and its literals run as written
- **Applies to**: the preparation of `ExecuteSql`'s statement and of Eval Gold execution
- **Rule**:
  - the agent's SQL and Gold SQL take the same wrapping rewrite (SL-I2, rewrite on): Gold is stored in the names it was
    written in, and semantic names are resolved just before execution, as for the agent's SQL. A physical name
    resolves to itself, because the Semantic Layer blocks name overlap at authoring time (SL-I5)
  - neither has its literals changed (CM-I13): Gold compares the code values it was written with (SE-I45)
  - on failure, the agent's error message includes the rewritten SQL as input for its self-correction
  - callers that need only references call the analyzer without the rewrite, and sites are produced either way
- **Why**: Gold must take the same path as the agent's SQL, or the same statement resolves differently in grading
  and in conversation. The agent wrote semantic names, so the statement the DB rejected is one it has not seen
  unless the error carries it.

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalComparisonJudge#goldRequest` · `SemanticSqlGateway#rewrite`
- **Tests**: `ExecuteSqlCarriesConvertedSqlTest`
<!-- /generated -->

#### CM-C14 · `RetrieveCodeMapping` answers by its arguments
- **When**: the query agent or the operator tools call `RetrieveCodeMapping` (one tool for both, CM-I13)
- **Evaluation**: first matching row, top to bottom

| # | Condition | return |
|---|---|---|
| 1 | `codeValues` together with `query` | reject |
| 2 | a `columnHint` that is not registered (matched case-insensitively) | reject, listing the registered Column Hints |
| 3 | no arguments | the Version's mappings: `columnHint`, `description`, `combinedColumns`, `valueCount` |
| 4 | `columnHint` + `query` | the top `topK` candidates: `rank`, `name`, `codeValues`; no score |
| 5 | `columnHint` + `codeValues` | per code value every name registered with it (`codes[].codeValue`, `names`); unregistered ones in `notFound`. Matched by the cell rule of CM-I7, never by similarity (`01` and `010` are different codes). Several names are listed with the one reverse would label first, never reduced to one (CM-I13). It searches the whole mapping, so the cap below does not apply |
| 6 | otherwise | `columnHint` alone: that mapping's names and every code, up to a cap, then `truncated` (collected mappings can be large) |

- **Also**: `combinedColumns` (`table.column` list) appears only for combined mappings, in rows 3 to 6 alike. The values
  are those reverse labeling reads (manual over collected, CM-A11). `combinedColumns` tells which columns a combined code
  concatenates in which order; an agent that concatenates them in that order in SELECT gets names in the result
  (CM-I15). Anything else to observe when writing codes in SQL is carried by `description`.
- **Why**: search is a rough aid for narrowing candidates; a number would make the agent choose by it.

<!-- generated: spec-links — do not edit -->
- **Code**: `CodeMappingService#entriesOf` · `CodeMappingService#findMapping` · `CodeMappingService#search` · `RetrieveCodeMappingHandler`
- **Tests**: none
<!-- /generated -->

#### CM-C15 · Reverse runs when the `ExecuteSql` response is built, and every reader sees the same labels
- **Applies to**: the reverse step
- **Rule**: when the `ExecuteSql` response is built, each result column is resolved as CM-I7 says (the SQL analysis,
  select column → underlying column, may help) and labeled row by row. The labeled result is the same in the agent's
  `ExecuteSql` response and in what the user is shown (the response's `sqls`, Column Label). A concatenated result
  column goes to the mapping with combined columns (CM-I15); the Semantic Layer's Join pairs are read only when the
  SQL's ON or WHERE could not link a column, since that analysis of join pieces is costly the first time.
- **Why**: one labeled result serves both readers, so they never see different values.

<!-- generated: spec-links — do not edit -->
- **Code**: `ReverseCodeMappingApplier#newBatchMapper`
- **Tests**: `ReverseCodeMappingApplierTest` · `ReverseCombinedCodeMappingTest`
<!-- /generated -->

#### CM-C16 · The operator tools edit definitions and manual codes on the conversation's Branch; a collection run and a JSON import are confirmation cards
- **Applies to**: Code Mapping edits through the operator tools
- **Rule**:
  - the agent adds, changes and deletes a Code Mapping and adds and removes manual codes, on the conversation's
    Branch, naming the mapping by its Column Hint (CM-C7).
  - running a collection and a JSON import are confirmation cards the person confirms, on the Code Mappings screen's
    path with the confirming person's roles (UX-I20); the agent never runs them itself. A JSON import takes a file from
    the session workspace (SBX-C3), not a payload in the call.
  - an auto code is never deleted, on either door: an unwanted one is hidden by a manual code of the same name
    (CM-A11).
- **Why**: a Code Mapping's authored part is Branch-isolated (CM-I1), so an agent edit lands in SV-I27's sandbox and
  is reviewed by Pull Request like any Semantic Layer edit, through the same service and write gate as the screen.
  A collection runs queries against the customer DB and a whole-file import replaces values at once, so a person
  confirms each; the file comes from the workspace because a whole file in a call would exceed UX-I22's payload size
  (ADR pcz014). Auto codes are shared by every Version that reads the same query, active main included, so a
  deletion would reach main without a Pull Request and last only until the next collection; a manual code hides one
  on the Branch and is reviewed like any edit.

<!-- generated: spec-links — do not edit -->
- **Code**: `ComponentFactory` · `quvi-data/src/main/resources/seed/tools.yaml`
- **Tests**: `CodeMappingCardHandlerTest` · `CodeMappingEditsTakeTheScreensPathTest` · `CodeMappingReadHandlerTest`
<!-- /generated -->

## 5. Intended asymmetries / exceptions

#### CM-A5 · Reverse applies to display surfaces, never to edit surfaces
- **Applies to**: any surface that shows query results
- **Rule**: reverse labeling is applied where values are shown and not where they are written. No edit surface exists
  today (no path edits a query result cell, FED-I13), so the rule filters nothing yet.
- **Why**: reverse overwrites cells with label strings; saving from such a surface would write labels to the origin,
  making a display step pollute stored values. Where "the shown value" and "the written value" part, the writing side
  sees codes. It is written now because a surface that edits will already hold the labeled values, and the judgment
  made then would come too late.

<!-- generated: spec-links — do not edit -->
- **Code**: `DbBrowseService#statementOf` · `FederationQueryExecutor`
- **Tests**: none
<!-- /generated -->

#### CM-A6 · Report reverse labels aliased result columns whether or not the statement splits
- **Applies to**: reverse labeling on the report path
- **Rule**: the report passes the alias trace (alias → source column) and the concatenations of the analysis it
  already runs to route the statement, as the chat path does, so aliased and combined result columns are labeled
  too. A statement split by source takes them from its Assembly SQL and the one more hop of CM-I19; a single-source
  statement takes them from its own analysis and takes no lineage hop.
- **Why**: the same saved report must not show a label or a code depending only on whether its statement split, and
  carrying the trace costs 0 extra analysis calls. A single-source result column is already a physical column; a
  lineage hop there would borrow the dictionary of a same-named column loaded into the same Query Scope.

<!-- generated: spec-links — do not edit -->
- **Code**: `FederationQueryExecutor`
- **Tests**: `ReportRelabelsAliasedColumnTest`
<!-- /generated -->

#### CM-A8 · No forced wipe; every invalidation comes from a data-change event
- **Applies to**: clearing the Code Mapping cache
- **Rule**: the cache is isolated and shared per versionId, regardless of user, so no wipe API keyed by user exists.
  Every invalidation follows CM-I5's table; no caller clears the cache "to be safe". The HTTP surface has none either:
  `POST /code-mappings/cache/clear` does not exist, and the event listener is the only caller that clears.
- **Also**: the entry lifetime (CM-I4) evicts too, and it is not a forced wipe. It has no caller, no user key and
  no HTTP surface: the lookup itself evicts one versionId on its own instance once the lifetime has passed. It exists
  only for writes made on another instance, which the event never reaches because it is delivered inside the JVM that
  published it (DEP-D8).
- **Why**: with many users on one Universe, user A's wipe would also throw away user B's cache. CM-I5's table covering
  every data-change path is an invariant, so a forced wipe signals distrust of it; a missing path is fixed by
  publishing there, not by adding a wipe. The lifetime does not excuse a missing path: on the instance that made the
  change, the user would still see the old codes until it runs out.

<!-- generated: spec-links — do not edit -->
- **Code**: `CodeMappingService#clearCache` · `CodeMappingService#clearCacheByUniverse` · `CodeMappingService#expireIfStale` · `SemanticCacheInvalidator` · `VersionCacheTtl`
- **Tests**: `SemanticCacheTtlTest`
<!-- /generated -->

#### CM-A9 · Authoring is on the Version axis, observation is shared; Code Mapping never straddles the axis halfway
- **Applies to**: the split of CM-I1
- **Rule**:
  - definitions and manual codes take the Version axis like other Semantic Layer data; auto codes and collection
    status are shared per collection key
  - **a merge of a branch that did not touch Code Mapping does not change main's Code Mapping**, even when another
    Pull Request changed main's manual values after the fork. When both sides edited one mapping, the 3-way conflict
    check catches it
  - **revert restoring Code Mapping is intended**: past main commits hold their own copy, the restored definitions show
    in that commit's diff, and revert is the approver's act
  - collection status belongs to (query, Operator), not to the mapping: a branch that changes the query or Operator
    shows the mapping as not yet collected; main's status does not follow
  - **Eval and the operator tools run in Branch context and use that Branch's Code Mapping.** Fork copies main's
    definitions, so mappings not edited on the Branch equal main's
- **Why**: straddling the axis lost data twice. ① 2026-08-05: a branch held a fork-time copy while edits happened on
  main directly, and merge overwrote main wholesale with that copy, deleting manual values someone else had added.
  ② 2026-09-03: after copying was stopped, rows still carried a version coordinate and were left out of diff and merge,
  but main advance copied them, so revert restored an old copy and deleted later mappings. Both are "edits off the
  axis, copies and overwrites on it". Fully on the axis, the premise is gone: main has no direct edit path (SV-I13), and
  merge applies per-mapping diffs. Auto codes stay off because collection is observation, not authorship: on the axis,
  a collection run on main could not change branch rows, and merge would overwrite main's new observation with the
  branch's old one, ①'s shape again, and tens of thousands of rows would be copied per commit. Separate dev and prod
  servers are no reason to skip approval: with approval inside the product (SV-I13), Code Mapping alone would have no
  answer to "who changed it and who approved".

<!-- generated: spec-links — do not edit -->
- **Code**: `CodeAutoValueStore#fingerprintOf` · `CodeMappingVersionService` · `SlMergeService`
- **Tests**: `CodeMappingVersionAxisTest`
<!-- /generated -->

### JSON surface — the coordinate is one Version

Code Mapping is exported and imported as JSON
(`GET /semantic-layer/code-mappings/export`, `POST /semantic-layer/code-mappings/import`). The coordinate is the
Version the person has picked: export reads it, **import writes to that branch** (rejected on active main,
CM-C7). SL export/import carries and reads a `codeMappings` of the same shape (SL-C8).

#### CM-J1 · Export carries manual values only
- **Applies to**: a Code Mapping export
- **Rule**: only manual values are exported; each item carries `autoValueCount`, recording in the JSON that "N values
  here must be refilled by collection". **Import does not read that key.** A mapping with 0 codes right after the move
  is normal; one collection run fills it.
- **Why**: auto values are derived again from `collectionQuery`, so moving them has no point, and for large
  dictionaries they are tens of thousands of rows that only bloat the payload.

<!-- generated: spec-links — do not edit -->
- **Code**: `CodeAutoValueStore#autoValueCount` · `CodeMappingPortabilityService#export`
- **Tests**: `CodeMappingPortabilityTest`
<!-- /generated -->

#### CM-J2 · The Operator is not exported; import sets it only where the collection changes
- **When**: import writes a mapping. `collectionOperatorUserId` is never exported: an account of the exporting
  deployment is not guaranteed to be the same person in the importing one
- **If any**:
  - the mapping is new
  - its collection query changes (leading and trailing whitespace ignored)
- **Then**: write the importing person as Operator
- **Otherwise**: leave the Operator
- **Why**: the Operator is part of the auto codes' key, so changing it whenever someone else imports the same JSON
  would make the mapping's auto codes disappear.

<!-- generated: spec-links — do not edit -->
- **Code**: `CodeAutoValueStore#normalizedQuery` · `CodeMappingPortabilityService#importJson`
- **Tests**: `CodeMappingPortabilityTest` · `CodeMappingReimportKeepsAutoValuesTest`
<!-- /generated -->

#### CM-J3 · Import never touches auto codes
- **Applies to**: a Code Mapping import
- **Rule**: auto codes are left, including those with the same name as an imported manual value; the imported manual
  value shadows them at read time (CM-A11).
- **Why**: auto codes are shared observation (CM-I1); an import is authorship on one branch.

<!-- generated: spec-links — do not edit -->
- **Code**: `CodeAutoValueStore` · `CodeMappingCrudService#deleteMapping` · `CodeMappingPortabilityService#importJson` · `CodeMappingPortabilityService#replaceManualValues`
- **Tests**: `CodeMappingPortabilityTest` · `CodeMappingReimportKeepsAutoValuesTest`
<!-- /generated -->

#### CM-J4 · Import validates rows like CRUD but skips instead of refusing
- **Applies to**: each item and row of an import
- **Rule**:
  - the same normalization and length limits as CM-C9 apply, but a failing row is skipped with a warning instead of
    refusing everything
  - *the same name → several codes*, rejected by manual registration, is imported with a warning only
  - skipped items go out in the summary's `warnings` with the reason: no `columnHint`, a row with an empty name or
    code, a `columnHint` repeated within the JSON
- **Why**: this path replaces wholesale (delete → insert), so fixing and re-uploading does not pile up earlier rows.
  The JSON may copy a dictionary already run that way, and losing it silently in the move is worse. A silent skip
  comes back as a report that "import does not take".

<!-- generated: spec-links — do not edit -->
- **Code**: `CodeMappingPortabilityService#importJson` · `CodeMappingPortabilityService#replaceManualValues` · `CodeValueValidator#normalize`
- **Tests**: `CodeMappingPortabilityTest`
<!-- /generated -->

#### CM-J5 · The payload is the `codeMappings` key alone
- **Applies to**: the export file
- **Rule**: no meta such as source Universe, Version or export time is carried. The export time lives in the
  downloaded file name (`code-mappings-YYYYMMDD-HHmm.json`).
- **Why**: the coordinate is always the Version *the requester picked*.

<!-- generated: spec-links — do not edit -->
- **Code**: `CodeMappingPortabilityService#export`
- **Tests**: `CodeMappingPortabilityTest`
<!-- /generated -->

#### CM-J6 · Import adds or overwrites by (version, Column Hint); manual values only when stated
- **When**: an import item is applied to the target branch
- **Evaluation**: first matching row, top to bottom

| # | Condition | write |
|---|---|---|
| 1 | `manualValues` is absent | the header only; manual values left (no statement) |
| 2 | `manualValues` is an empty array | the header, and clear every manual value |
| 3 | otherwise | the header, and replace the manual values wholesale |

- **Also**: the header (`columnHint`, `description`, `collectionQuery`, `schedule`) is written even without values. An
  update overwrites: a `description` or `collectionQuery` removed in the JSON is removed in the target, unlike CRUD's
  partial update that skips nulls.
- **Why**: a JSON item is the full statement of its header; only the values key distinguishes "say nothing" from
  "empty".

<!-- generated: spec-links — do not edit -->
- **Code**: `CodeMappingPortabilityService#importJson` · `CodeMappingPortabilityService#replaceManualValues`
- **Tests**: `CodeMappingPortabilityTest`
<!-- /generated -->

#### CM-J7 · Code Mapping's own import deletes only when asked to
- **When**: a mapping is in the target branch but not in the imported JSON
- **If all**:
  - the request carries `deleteMissing=true` (the person asks for it explicitly and then confirms)
- **Then**: delete the mapping through the CRUD delete path
- **Otherwise**: leave it
- **Also**: SL import differs: a `codeMappings` block present is read as the Version's full declaration, because it
  always writes a new branch and deletions show in the diff (SL-C8).
- **Why**: reading "absent from the JSON" as intent to delete would let one partial file erase a branch's dictionary.
  Delegating to the CRUD path keeps one copy of child (code value) cleanup and invalidation; two copies would leave one
  side with orphan rows.

<!-- generated: spec-links — do not edit -->
- **Code**: `CodeMappingController#importJson` · `CodeMappingCrudService#deleteMapping` · `CodeMappingPortabilityService#importJson`
- **Tests**: `CodeMappingImportCollationTest` · `CodeMappingPortabilityTest`
<!-- /generated -->

#### CM-A10 · Synonyms: registration is allowed, reverse shows the longer name
- **Applies to**: several names registered with one code (e.g. "카뱅" / "카카오뱅크" → 004528)
- **Rule**: this is normal use and is not blocked. Retrieval returns the same code for any of the names. Reverse can
  attach only one label per code: it takes **the longer name**, and on equal length the lexicographically first.
- **Also**: this differs from what CM-C9 row 5 holds back: *one name → several codes* is rejected unless declared,
  since the agent writing that name's codes would compare against all of them; *several names → one code* is the
  synonym case here and allowed.
- **Why**: abbreviations and full names are commonly registered together, the full name is the one to show, and it is
  usually longer. The tie-break exists so that the winner is not decided by the name map's iteration order, which
  would show different labels for the same data; admins must be able to reproduce a result.

<!-- generated: spec-links — do not edit -->
- **Code**: `CodeMappingService#putLabel` · `CodeMappingService#reverseMapping`
- **Tests**: `CodeMappingServiceTest`
<!-- /generated -->

#### CM-A11 · Manual shadows auto, at read time
- **When**: the name map, the reverse map or a value list is read for a name
- **If all**:
  - the name has a manual value
- **Then**: shadow its auto values: read only manual ones
- **Otherwise**: read the auto values
- **Also**: storage keeps both: collection also stores rows whose names overlap manual ones, and manual writes do not
  delete same-name auto rows. No handle deletes auto codes; the next collection would refill them, and an unwanted
  value is shadowed by a manual one of the same name. **Several manual rows with one name stay**: one name with many
  codes is a supported form enabled on purpose (CM-C9 row 5), not an accident.
- **Why**: if the result allowed both, the name map would become name → [code A, code B], the agent writing that
  name's codes would silently widen its WHERE to both, and the reverse label would depend on insert order; the same act (registering a name by hand) must not
  end differently depending on when collection ran. It is kept at **read** time, not write time, because auto codes
  live in a shared slot (CM-I1): a branch's manual registration deleting them would be a cross-axis write changing
  what main reads, and deleting the manual value (or discarding that branch) would bring the shadowed auto value back
  without a collection.

<!-- generated: spec-links — do not edit -->
- **Code**: `CodeAutoValueStore#effectiveValues` · `CodeAutoValueStore#merge` · `CodeAutoValueStore#valuePage` · `CodeMappingService#buildForwardMapByVersionId`
- **Tests**: `CodeMappingCollectionServiceTest` · `CodeMappingServiceTest` · `CodeMappingVersionAxisTest` · `CodeValuePageTest`
<!-- /generated -->

#### CM-A12 · Auto-collection works on active main too; there is no write gate
- **When**: Collect is requested for a mapping in any Version, active main included. Collection is observation and
  writes no Version row (definitions, manual codes), only its collection key's shared slot
- **Evaluation**: first matching row, top to bottom

| # | Condition | collect |
|---|---|---|
| 1 | the mapping has no collection query (manual only) | no: reject as a failure, leaving the collection status |
| 2 | the person is not a Semantic Layer Maintainer | no: reject |
| 3 | the collection query is not a SELECT-only statement | no: reject |
| 4 | the collection source does not derive to exactly one | no: reject |
| 5 | otherwise | yes |

- **Also**: collection status, Operator and Collect are offered only for mappings with a collection query, and
  Collect only to a Maintainer. Scheduled collection (CM-I14) is not a person running it and is not gated here:
  its query, Operator and schedule came into main through a Pull Request.
- **Why**: so Collect stays available on main, where definition editing is locked. Writing failed on a mapping without
  a collection query would make a mapping with sound values look broken. Row 2 asks for a Maintainer because a Collect
  changes, without a Pull Request, the values active main reads at once; the Maintainer is the one role that may
  change main alone.

<!-- generated: spec-links — do not edit -->
- **Code**: `CodeMappingCollectionService#collect` · `CodeMappingController#collect` · `PhysicalSqlGateway#unshaped`
- **Tests**: `CodeMappingCardHandlerTest` · `CodeMappingCollectionServiceTest` · `CodeMappingRoleGateTest`
<!-- /generated -->

#### CM-A13 · Full prewarm warms only main versionIds
- **When**: the application starts
- **Rule**: for every Universe, only the active main versionId is prewarmed. Entries exist per requested versionId
  (CM-I4), so the first lookup through a Branch builds once more.
- **Why**: that is cheaper than prewarming as many entries as there are Branches.

<!-- generated: spec-links — do not edit -->
- **Code**: `CodeMappingService#eagerLoadAll` · `CodeMappingWarmup`
- **Tests**: none
<!-- /generated -->

#### CM-A14 · Startup prewarm is best-effort; every other call is strict
- **Applies to**: semantic lookups
- **Rule**: at startup, a failing DB Source does not stop the prewarm of the others. Every other semantic lookup
  (agent turn, SQL run, Column Label resolution, admin CRUD) is strict: a missing main Version or a failed lookup
  propagates as an explicit error. No catch-and-degrade pattern exists in the lookups themselves.
- **Why**: startup's lifecycle is separate from users'. If one damaged DB Source kept the application from starting,
  users of other DB Sources would suffer too. On a user's request path a missing main itself violates the spec
  (CM-C5), so it must reach admins at once as an explicit error, not a silent degrade.

<!-- generated: spec-links — do not edit -->
- **Code**: `CodeMappingService#buildForwardMapByVersionId` · `CodeMappingService#eagerLoadAll` · `ColumnHintResolver#buildAnchorColumns`
- **Tests**: `CodeMappingEagerLoadIsolationTest` · `CodeMappingServiceTest` · `JoinColumnEqualitiesStrictTest` · `MissingMainVersionIsAnExplicitErrorTest`
<!-- /generated -->

#### CM-A15 · The isolation unit is the Universe, not the user
- **Applies to**: how a request fetches Semantic Layer Versions and Code Mapping
- **Rule**: both are isolated per Universe; no per-user filter is applied. (Contrast: things **not** under Semantic
  Layer Version management, such as Column Label, Saved SQL, reports and dashboard settings, hang on the
  Universe without a versionId. Code Mapping keeps definitions and manual codes on the Version axis and auto codes in
  a shared slot within the Universe.)
- **Why**: SL export/import works per Universe and bundles them together; if isolation units differed per kind,
  export-import would not be complete.

<!-- generated: spec-links — do not edit -->
- **Code**: `CodeMappingCrudService#getMappings` · `CodeMappingRepository` · `CodeMappingService#loadCodeMappingsByVersion`
- **Tests**: `CodeMappingServiceTest`
<!-- /generated -->

#### CM-A16 · Data and the Version's settings are shared by SL export/import; other settings by the Universe
- **Applies to**: sharing Semantic Layer data (semantic tables, mappings) between users
- **Rule**: point at the same Universe, or SL export on one side and import on the other, triggered by a person. No
  automatic or forced sharing between Universes exists. The settings that live on the
  Version (UNI-I9) travel in the SL export's `settings` block like the rest of the Version's data; settings outside the
  Version are shared only by pointing at the same Universe, with no separate sharing device. Import writes only the target Version's rows,
  prompts, tools, response formats and rules included (ADR `0096`).
- **Why**: data sharing that a person decides explicitly keeps the impact of changes traceable. Automatic sharing lets
  one user's change silently affect another's results, a production drift risk.

<!-- generated: spec-links — do not edit -->
- **Code**: `CodeMappingPortabilityService` · `SlExportImportService#importAsNewBranch` · `SlExportImportService#mergeImport`
- **Tests**: `CodeMappingPortabilityTest`
<!-- /generated -->

#### CM-A17 · The retriever is in-process text similarity with a plug-in slot, no vector DB
- **Applies to**: the retriever
- **Rule**: no external vector DB or embedding index. The retriever is a weighted sum of in-process text-similarity
  strategies, pluggable as strategies with weights. The default is token match (0.6) + romanization (0.4). Auxiliary
  strategies (Levenshtein, Jaro-Winkler, …) stay pluggable for experiments and tuning but are not in the default.
  Algorithm, threshold and weight tuning are infrastructure (§6); *no vector DB* is stated here as the starting point
  of the trade-off when an external vector store is proposed.
- **Why**: two reasons on different axes; mixing them yields the wrong inference "no embedding because words are
  short".
  - **lexical fits because query and candidates are both short words.** The query is the value the user named
    ("카뱅") as the agent passes it, the candidates are short Korean/English registered names ("카카오뱅크").
    Word-to-word matching (notation variants, romanization, jamo) is what hybrid lexical does well at narrowing, with
    weights tuned finely and measured by eval. It only narrows: the agent picks among the candidates (CM-I13). The
    score is an arbitrary weighted sum of character overlaps with no "same meaning" scale, so it ranks candidates
    against each other and is never a threshold or shown to the agent (CM-C14).
  - **embedding is excluded because codes are many and change often.** The candidate set is prebuilt per cache unit
    (versionId) and renewed on each collection; an embedding index would re-embed and invalidate each time (memory,
    init time, external dependency; the `C × V` term in `system/SERVER_SPEC_BASE.md` is this cache's size), and that
    cost exceeds the accuracy gained for short-word matching.

<!-- generated: spec-links — do not edit -->
- **Code**: `CodeMappingService#loadRetrieverByVersion` · `CodeRetriever` · `CodeRetriever#WeightedStrategy` · `SimilarityStrategy`
- **Tests**: none
<!-- /generated -->

## 6. Out of scope

- **Per-user isolation.** Users sharing a Universe get the same Semantic Layer and Code Mapping data. Different rules
  per user mean separate Universes; sharing is explicit by SL export/import (CM-A16).
- **A separate "deployed" Version.** Runtime reads the current active main's versionId directly; "deployed" is only a
  synonym of active main, not another axis.
- **Normalization algorithms for mapping values** (trim, case, romanization): infrastructure. The spec promises only
  what a mapping result means.
- **Similarity algorithm, threshold, re-ranking**: retriever infrastructure (embedding model, threshold, top-k
  re-ranking). The spec stops at "narrowing candidates by similarity is the system's responsibility".
- **Automatic domain rules**: retired with SMQ, together with their entity, rules and admin CRUD (ADR `0001`). With raw
  SQL, AST decomposition and edit accuracy cannot guarantee automatic domain rules; domain rules that must follow
  operational change go to prompt instructions or application code.
- **Column Label**: Korean labeling of result columns is Universe-level data independent of Version, a separate spec.

## Appendix

### Open questions

- **CM-I8 — whose Semantic Layer resolves the Column Hint?** Option "the Version in use": a branch request resolves
  against that branch's Semantic Layer, as CM-I4 (the name map's key is the column *that Version's* Semantic Layer
  resolves) and CM-C6 (a search test runs in the mapping's Version) say. Option "active main": the former contract
  sentence said Column Hints resolve against the active main Version's semantic columns. Today the code resolves against the
  Version passed in.
- **Retriever model, embedding backend, threshold**: today quvi-data's internal retriever handles it. An external vector DB
  reopens CM-A17; embedding backend changes, thresholds and weight tuning are infrastructure decisions for another
  spec.

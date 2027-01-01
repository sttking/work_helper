# Query Breakdown — Business Intent

> ID prefix: QB
> Related: `../../README.md` §"검증은 부가 기능이 아니라 답변의 후반부다" (why verification is part of
> the answer) · `sql_execution.md` (a write asked on its breakdown, SX-C6) · ADR
> [`ettnq4`](../adr/ettnq4-a-statement-that-is-not-read-only-runs-once-a-person-approves-it.md) (writes on approval)

## 1. Purpose / Why

So that a user who cannot read SQL can check what the system queried, the executed SQL is broken
down into a criteria table (metrics, filters, grouping, ordering, row limit) shipped with the result. The result table cannot show whether the query was right, and SQL text checks nothing for a
non-developer; the breakdown is the means of trust in between.

## 2. Vocabulary

### States

| State | Meaning |
|---|---|
| classified | An item given as structure: column, operator, value. |
| raw entry | A predicate or expression the vocabulary cannot express, shown as its SQL fragment verbatim. |
| partial | The breakdown does not represent the whole query: it has a CTE, UNION or subquery, a hierarchical query (START WITH / CONNECT BY), a sampled source (TABLESAMPLE) or a pivoted or unpivoted source (PIVOT / UNPIVOT), or a condition was set aside (QB-C5). |
| `nullable` / `sampled` / `set_branch` / `inner` | A scoped filter's `scope`: an outer join's nullable side; a sampling, window or correlation layer; a set branch; any other inner position, sweep-only ones included (QB-C6). |

### Actions

| Action | Meaning |
|---|---|
| break down | Compute an item query's breakdown, or a write's (QB-C12). |
| estimate | Read the number of rows a write would change from the engine's plan, without running the write. |
| place | Give a predicate its one position (QB-I11). |
| lift | Place an inner layer's predicate in `filters`. |
| set aside | Place a predicate in `scoped_filters` with its `scope`. |
| keep raw | Carry a structure as a raw entry. |
| flag | Set the partial signal. |
| display | Show in query view mode. |
| withdraw | Stop showing the breakdown table. |
| store | Save the breakdown with its message. |
| expose | Carry the breakdown in a response channel. |

### Other terms

- **Breakdown**: a summary of the executed SQL's outermost SELECT in five buckets, keyed `metrics` /
  `filters` / `group_by` / `order_by` / `limit` (inherited from the old DSL vocabulary). Their display
  names, 지표 / 조건 / 분류 기준 / 정렬 기준 / 개수 제한, belong to the client (QB-I10).
- **Item query**: one executed SQL of a response. Each gets its own breakdown.
- **Write breakdown**: the breakdown of a write (SX-C6) put to a person before it runs: what it does, to what, where,
  with which values, how many rows, and what it does outside the DB (QB-C12).
- **Set branch**: each SELECT of a set operation (UNION/INTERSECT/EXCEPT). Each has its own five buckets.
- **Scoped filter**: a condition where lifting changes its meaning (a sampling or window layer, an
  outer join's nullable side, a set branch, an inner post-aggregation condition). It sits apart from
  `filters` with its position's name; in `filters` it would falsely say "the result was filtered by this".
- **Accounting**: the `coverage` counts (QB-C7), measuring completeness in live service; `scoped` 0
  means every condition sits in `filters`.
- **Deep key**: `clause_breakdown.deep`, a scope-recursive extraction for Column Label (additive, for
  machines). The client ignores it; buckets and partial mean the same without it. ⚠️ **No
  consumer**: it fed the label generation quvi-data no longer runs (CL-I1). Whether it stays is judged separately.
- **Query view mode**: a mode a user turns on to check the query easily and exactly; the breakdown
  table and the SQL text show only in it (QB-A1).

## 3. Invariants

#### QB-I1 · The breakdown keeps the executed SQL's meaning
- **Applies to**: everything a breakdown shows
- **Rule**: it never differs in meaning from the executed SQL. The inexpressible (OR/NOT
  combinations, column-to-column comparison, a subquery in value position, an unclassifiable
  predicate) is kept raw whole, never simplified. Above all where **values change while the table
  looks fine**: other set branches, a window frame (`ROWS BETWEEN …`: a moving sum reads as a plain
  sum), DISTINCT in an aggregate (a count of kinds passes as rows), `SELECT DISTINCT`. None is left
  out because only the outermost is read.
- **Why**: the breakdown is a means of trust; a wrong summary does more harm than none.

<!-- generated: spec-links — do not edit -->
- **Code**: `ClauseBreakdown#classifyLeaf` · `ClauseBreakdown#metrics` · `ClauseBreakdown#setOperation`
- **Tests**: `ClauseBreakdownTest`
<!-- /generated -->

#### QB-I2 · No silent partial display
- **Applies to**: a breakdown that does not represent the whole query
- **Rule**: flag it; the user is always shown that it is partial. **"Cannot be broken down" is not
  "not shown"**: an inner condition false in `filters` is set aside (QB-C5), and set branches get
  their own buckets (QB-C1). A partial signal alone would make the condition the user wanted to check vanish.
- **Why**: reading the outer query as the whole is the worst failure mode.

<!-- generated: spec-links — do not edit -->
- **Code**: `ClauseBreakdown#build` · `ClauseBreakdown#liftInheritedFilters`
- **Tests**: `ClauseBreakdownTest` · `SqlAnalyzerTest`
<!-- /generated -->

#### QB-I11 · No predicate vanishes
- **Applies to**: every predicate in the WHERE, PREWHERE, HAVING and QUALIFY of each SELECT
- **Rule**: each has **exactly one position** in the output: `filters`, scoped filters, or a raw
  fragment (verbatim inside one counts). Zero is a defect, and so is two. Removing a shape the
  vocabulary cannot express is forbidden; an unreached position is set aside even unnamed (QB-C6).
  Outside this accounting: predicates attached elsewhere (an aggregate's `FILTER` clause) and
  non-predicates (projections, grouping and ordering keys and their modifiers). A JOIN's ON is a join
  condition, not a criterion, and never in scope.
- **Why**: QB-I1 violations always came as erasing the inexpressible; fixing instances does not stop
  the next, so the algorithm blocks it structurally. Both sides are one AST, so it is checkable
  exhaustively without answer data.

<!-- generated: spec-links — do not edit -->
- **Code**: `ClauseBreakdown#descend` · `ClauseBreakdown#gatherScoped` · `ClauseBreakdown#sweepUnaccounted`
- **Tests**: `AnalyzeCorpusTest` · `ClauseBreakdownTest`
<!-- /generated -->

#### QB-I3 · Display-only derivation
- **Applies to**: the breakdown
- **Rule**: no failure of its derivation blocks the main response (the result table); only the breakdown is missing.
- **Why**: an add-on display must not threaten the main function's availability.

<!-- generated: spec-links — do not edit -->
- **Code**: `SqlAnalyzer#analyze`
- **Tests**: `RefusedBreakdownStartKeepsTheRowsTest`
<!-- /generated -->

#### QB-I4 · The breakdown is deterministic
- **Applies to**: the breakdown and the names it shows
- **Rule**: no LLM call anywhere. The breakdown is derived from the statement's analysis alone, and an item shows the
  name the statement wrote, never one made up for it.
- **Why**: display consistency, cost and latency.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: `AnalyzeCorpusTest`
<!-- /generated -->

#### QB-I5 · No extra round trip
- **Applies to**: computing the breakdown
- **Rule**: it rides on the SQL analysis execution already does: no added analysis call, no serial
  latency. Two exceptions:
  - a Federation SQL, whose execution analyzes only its pieces and its Assembly SQL, never the statement
    the agent wrote (QB-I6): that statement is analyzed once more, with one Semantic Layer load and at
    most one try per dialect of its sources plus the substrate's, run alongside piece extraction rather
    than after the rows. Only two runs skip it, since their rows feed a comparison or a curation input and
    never reach a person's answer: grading's gold run and Code Mapping collection. Other runs that return no
    breakdown (report datasets, notification and event conditions) still pay it.
  - a statement that calls a fit function, whose execution analyzes only the statement with each call replaced by its
    computed table: the statement the agent wrote (QB-I6) is analyzed once more, on the substrate's dialect alone. The
    call is carried as one raw entry in `scoped_filters`, scope `inner`, its input's predicates verbatim inside it (QB-I11).
- **Why**: a cost ceiling for a display derivation.

<!-- generated: spec-links — do not edit -->
- **Code**: `SemanticSqlGateway#rewrite` · `SqlAnalyzer#analyze`
- **Tests**: `FederationSqlRunnerTest`
<!-- /generated -->

#### QB-I6 · Agent vocabulary
- **Applies to**: the SQL that is broken down
- **Rule**: break down the SQL the agent wrote, before system rewrite is applied. The tables and columns it
  names are normalized to semantic names once, where the statement is first analyzed: a physical name the agent
  wrote (SL-I3) reads as its semantic table's or semantic column's name.
- **Why**: Semantic Layer names and the values as the agent wrote them survive, at the question's vocabulary
  level; the physical vocabulary after rewrite is unfit for user checking. The agent may write either name for
  one table, and a breakdown, a label lookup or a count keyed by the name as written would split one table in
  two; normalizing at the one place every reader takes the analysis from fixes them all together.

<!-- generated: spec-links — do not edit -->
- **Code**: `FederationSqlRunner#authoredFirstPass` · `SemanticSqlGateway#authoredFirstPass` · `SemanticSqlGateway#named` · `SemanticSqlGateway#rewrite` · `SqlAnalyzer#analyze`
- **Tests**: `FirstPassNamesTest` · `GatewayFirstPassNamesTest` · `SqlAnalyzerTest`
<!-- /generated -->

#### QB-I8 · Stored as a snapshot
- **Applies to**: a stored breakdown
- **Rule**: store it with its message as generated; never recompute or migrate it.
- **Why**: recomputing a display derivation is not worth its cost; vanished columns and changed
  meanings are very rare and handled separately.

<!-- generated: spec-links — do not edit -->
- **Code**: `ChatMessageService`
- **Tests**: none
<!-- /generated -->

#### QB-I9 · Exposure channels
- **Applies to**: every response that returns the result of an executed SQL whose breakdown exists
- **Rule**: expose the breakdown with that result, whichever channel returns it:
  - the data surface's direct `ExecuteSql` result and its Data Endpoint results (`CreateDataEndpoint`,
    `UpdateDataEndpoint`, `CallDataEndpoint`, `ReadDataEndpoint`);
  - the table an agent draws in a chat answer from such a result.

  A failed attempt carries none. A response that returns rows of a result already returned (a row page, a download)
  does not repeat it. The breakdown travels as untyped JSON with a test-locked schema; additive: consumers tolerate
  missing or extra fields. Carriers: QB-A2.
- **Why**: the breakdown is the reader's check on the result (§1), and the person a result reaches does not pick the
  door it came through: an answer relayed by an outside agent, an API caller or the chat agent needs the check
  as much as one asked on the chat screen. Failed attempts made data-surface answers run to thousands of tokens, so
  they carry none (ADR [jwy88z](../adr/jwy88z-query-breakdown-rides-every-channel-that-returns-a-result.md)).

<!-- generated: spec-links — do not edit -->
- **Code**: `McpDataEndpointService#breakdown` · `Nl2sqlSqlItem`
- **Tests**: `ExecuteSqlCarriesQueryBreakdownTest` · `McpDataEndpointServiceTest` · `Nl2sqlResponseSerializationTest`
<!-- /generated -->

#### QB-I10 · Display strings belong to the client
- **Applies to**: the server payload
- **Rule**: it carries only the English bucket keys. Bucket names, natural-language operators and the
  view title belong to the client.
- **Why**: per-customer wording stays a front-end matter; the server contract does not shake with it.

<!-- generated: spec-links — do not edit -->
- **Code**: `ClauseBreakdown`
- **Tests**: none
<!-- /generated -->

## 4. Contracts

#### QB-C1 · Breakdown output
- **Applies to**: each successful item query of a response
- **Rule**:
  - it carries its breakdown: five buckets and the partial signal. Each item is classified or a raw
    entry, nothing between.
  - beside the buckets: `distinct` when rows are collapsed; `scoped_filters` when inner conditions
    were set aside; `set_operation` when the outermost is a set operation (operator, ALL or not, five
    buckets per set branch, and the combined result's `order_by` and `limit`).
  - set branches are listed in execution order (set operations group left to right). `combinations`
    carries one entry per join: `combinations[i]` is the operator and ALL-or-not that joins branch i+1
    to the result combined so far, plus that partial result's own `order_by` and `limit` when an inner
    set operation ends there with them. The outermost operator alone never stands for the whole chain.
  - an inner set operation grouped first on the right (by parentheses) is flattened only when it has
    the same operator and ALL-or-not as its join, the operator is UNION or INTERSECT, and it has no
    ordering or row limit of its own. Otherwise it is one set branch carried as a raw entry
    (`raw_sql`); its predicates count as carried.
  - the first set branch has the flat buckets' content, but the combined result's `order_by` and
    `limit`, when present, replace the flat ones. A consumer unaware of set branches reads the five
    buckets (additive); one drawing them reads each branch's own ordering and limit there, and the
    combined result's in `set_operation`.
- **Why**: one definite form per item; old consumers keep working while every set branch shows (QB-I2).

<!-- generated: spec-links — do not edit -->
- **Code**: `ClauseBreakdown#buckets` · `ClauseBreakdown#build` · `ClauseBreakdown#setOperation`
- **Tests**: `ClauseBreakdownTest`
<!-- /generated -->

#### QB-C2 · Facts that travel with a metric
- **Applies to**: each `metrics` item
- **Rule**: besides the aggregate function name, it carries **whether the argument is DISTINCT** and
  its **window notation (function name and frame text)**. When its expression holds two or more aggregate or window
  calls and any of them is DISTINCT or a window, neither fact is tied to the metric: the expression is kept raw beside
  the name (`raw_sql`), unless the name already is that expression.
- **Why**: these change the value; with the name alone the table calls different metrics by one name.

<!-- generated: spec-links — do not edit -->
- **Code**: `ClauseBreakdown#hasDistinctArgument` · `ClauseBreakdown#metrics` · `ClauseBreakdown#windowOf`
- **Tests**: `ClauseBreakdownTest`
<!-- /generated -->

#### QB-C3 · Columns of a raw entry
- **Applies to**: a predicate kept raw whole
- **Rule**: the columns it touches are carried separately (`columns`).
- **Why**: one side being an expression makes it raw (`dt <= TO_DATE(other,'fmt')`); without its columns a reader
  could not tell what the predicate is about.

<!-- generated: spec-links — do not edit -->
- **Code**: `ClauseBreakdown#attachColumnRefs` · `ClauseBreakdown#walkPredicate`
- **Tests**: `ClauseBreakdownTest`
<!-- /generated -->

#### QB-C4 · Splitting conditions
- **Applies to**: conditions placed in `filters`
- **Rule**: only AND combinations split into items. A comparison is normalized to the column's side
  (the operator is inverted when the value is on the left). A HAVING condition is marked as an
  aggregate condition.
- **Why**: each item reads one way round; what AND cannot carry is kept raw (QB-I1).

<!-- generated: spec-links — do not edit -->
- **Code**: `ClauseBreakdown#classifyLeaf` · `ClauseBreakdown#walkPredicate`
- **Tests**: `ClauseBreakdownTest`
<!-- /generated -->

#### QB-C5 · Lifting inner WHERE (inherited conditions)
- **Applies to**: a WHERE predicate of a layer below the outermost
- **Evaluation**: first matching row, top to bottom

| # | Condition | place |
|---|---|---|
| 1 | its source is an outer join's nullable side (LEFT's right, RIGHT/FULL), a UNION branch, a CTE referenced at any nullable position (even if also required) or a sampling, window or correlation layer (LIMIT/OFFSET, DISTINCT, QUALIFY, LATERAL) | set aside |
| 2 | its source is required: the FROM driving table, an INNER/CROSS/comma join source, a CTE referenced only at required positions, a pass-through subquery, or the aggregation layer above one | lift |
| 3 | otherwise | set aside (QB-C6) |

- **Also**: a required source has a row with every output row; a pre-aggregation WHERE filters the
  aggregate's input, so it holds for every output row and group. A post-aggregation HAVING is not
  lifted. A required source's WHERE lifts even when outer joins share its layer (choosing sources
  settles the nullable boundary). Setting aside also flags (QB-I2).
- **Why**: a condition true for *only some rows*, or ambiguous, changes the meaning in `filters`. Not
  lifting is not discarding.

<!-- generated: spec-links — do not edit -->
- **Code**: `ClauseBreakdown#canLiftThrough` · `ClauseBreakdown#gatherScoped` · `ClauseBreakdown#liftInheritedFilters` · `ClauseBreakdown#requiredSources`
- **Tests**: `ClauseBreakdownTest`
<!-- /generated -->

#### QB-C6 · Reach of scoped filters, and the last net
- **Applies to**: predicates below the outermost layer
- **Rule**: scoped filters take inner layers' HAVING and QUALIFY as well as WHERE. Positions not
  reached through FROM/JOIN (a subquery inside a value computation, a CTE whose body could not be
  chosen, **shapes yet to come**) are caught by a final sweep of every scope, which sets aside each
  remaining predicate as `inner`: unnamed, but not vanished.
- **Why**: this is where QB-I11 is guaranteed.

<!-- generated: spec-links — do not edit -->
- **Code**: `ClauseBreakdown#collectScopedPredicates` · `ClauseBreakdown#sweepUnaccounted` · `ClauseBreakdown#walkRemaining`
- **Tests**: `AnalyzeCorpusTest` · `ClauseBreakdownTest`
<!-- /generated -->

#### QB-C7 · Accounting output
- **Applies to**: every breakdown
- **Rule**: it carries `coverage`: `rendered`/`raw` split the carried items; `scoped` counts those
  outside `filters`; `predicates` counts predicates that got a position (the query's total when
  QB-I11 holds). The first set branch, being the flat buckets' content, is not counted twice.
- **Why**: completeness is counted in live service, not assumed.

<!-- generated: spec-links — do not edit -->
- **Code**: `ClauseBreakdown#accountedPredicates` · `ClauseBreakdown#coverageOf`
- **Tests**: `AnalyzeCorpusTest` · `ClauseBreakdownTest`
<!-- /generated -->

#### QB-C8 · What the query view mode displays
- **Applies to**: a response shown in the query view mode
- **Rule**:
  - the person can see the result table, the breakdown table and the SQL text; checking the breakdown or the SQL
    never costs them the result.
  - the answer also carries a short summary of the breakdown, so the reading can be checked from the answer itself:
    one item per metric, filter and grouping key, in the same words as the breakdown table (QB-I4). It holds nothing
    the breakdown does not carry (no inferred period); ordering, row limit and scoped filters are only in the table.
    From an item the person can ask a new question that changes that item and keeps the rest; this never edits the
    executed statement, and the answer already given stays. A partial breakdown's summary says it is partial too
    (QB-I2).
  - **the person is told a breakdown is partial without having to reveal anything** (QB-I2). Where the SQL is hidden
    the notice does not point to the SQL text.
  - a response with no breakdown shows only the SQL text (additive: old or unsupported messages).
  - when the user edits the statement and runs it again, withdraw the breakdown table.
- **Why**: a notice that needs revealing is silent partial display. The breakdown belongs to the
  statement the answer ran; left in place it would describe another query than the result shown.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### QB-C12 · Write breakdown
- **Applies to**: a write ExecuteSql would ask a person about (SX-C6), one breakdown per statement, in order
- **Rule**: it carries
  - `action`: the statement's verb (INSERT, UPDATE, DELETE, MERGE, CREATE, ALTER, DROP, TRUNCATE, GRANT, …), and for a
    SELECT with a side effect the reason SX-C3 gave;
  - `target`: the tables and objects it writes, defines or grants on, as they run: resolved and qualified (SX-C6);
  - `filters`: the rows an UPDATE, DELETE or MERGE reaches, with QB-I11's positions; one with no condition is
    marked as reaching every row;
  - `values`: the columns set and their values; for an insert from a query, that query's own breakdown;
  - `scale`: the estimated row count, when the dialect's plan gives one; absent otherwise, never filled by running it,
    and absent for a raw entry (QB-A5);
  - `outside_effects`: what it does beyond the DB: server files, outside connections, shell, extension loads, the
    functions of SX-C5;
  - `permission`: grants and revokes, user and role changes, identity switches, definer functions and triggers;
  - `partial` and raw entries for what it cannot explain: dynamic SQL, procedural blocks, any part that cannot be
    read, verbatim (QB-I2). Text that cannot be read at all is one raw entry.
- **Also**: the person sees `outside_effects`, `permission` and raw entries before the rest. Names are the physical
  names that run, after resolve names and the DB Source's schema (SX-C6), never normalized back to semantic names
  (QB-I6).
- **Why**: the person approving a write judges it by these facts; a summary that dropped any of them would let a
  write pass on a reading it does not have (QB-I1).

<!-- generated: spec-links — do not edit -->
- **Code**: `Parser#parseStatements` · `WriteBreakdown#extract`
- **Tests**: `McpDataSurfaceWriteDecisionTest` · `WriteBreakdownTest` · `WriteNameResolutionTest`
<!-- /generated -->

## 5. Intended asymmetries / exceptions

#### QB-A1 · Both the breakdown table and the SQL text are offered
- **Applies to**: the query view mode
- **Rule**: this looks like duplication but is deliberate: the breakdown is a non-developer's summary
  check, the SQL text the exact check, complements with different readers, so not one gate. The person
  can check either without the other; where the SQL text is not shown the breakdown table still is, as
  the only means of checking.
- **Why**: the table's reader cannot read SQL, so neither is an attachment of the other.

<!-- generated: spec-links — do not edit -->
- **Code**: `ChatSurface`
- **Tests**: none
<!-- /generated -->

#### QB-A2 · The carrier differs per channel
- **Applies to**: QB-I9's channels
- **Rule**:

| Channel | Carrier |
|---|---|
| chat table part | `query_breakdown` in the table part |
| data surface (direct SQL result, Data Endpoint result) | `queryBreakdown` on the result, without the deep key |

- **Rule (derivation)**: every channel carries the first-pass breakdown as analyzed, so it has no labels, no evaluated
  constants and no Code Mapping names.
- **Why**: one breakdown, following each envelope's own shape. The data surface's reader is a model that pays for
  every token, and the deep key carries nothing for it (nothing reads it); the buckets and the partial
  signal mean the same without it. The direct SQL result and the Data Endpoint result are the SQL as the caller
  wrote it, and a label or evaluated value is a reading aid for a person at a screen, not for the model that wrote
  the SQL.

<!-- generated: spec-links — do not edit -->
- **Code**: `Nl2sqlSqlItem` · `TablePart`
- **Tests**: `Nl2sqlResponseSerializationTest`
<!-- /generated -->

#### QB-A5 · A write's breakdown runs the DB once
- **Applies to**: a write breakdown (QB-C12) beside QB-I3, QB-I4 and QB-I5
- **Rule**:
  - estimate is one plan request to the DB per statement, outside QB-I5's ceiling; a failed estimate leaves `scale`
    absent. It is sent only for a statement read whole, alone; never for a raw entry, text that cannot be read or
    several statements at once, since a statement the check did not read would run in it before anyone is asked.
  - a breakdown that fails is not missing: the statement is asked as one raw entry, `partial` (QB-I3 keeps the main
    response; here the main response is the question to the person).
- **Why**: a person deciding whether to run a write needs its scale before it runs, which a read's breakdown, shown
  after its rows, does not; the person approves on the breakdown's deterministic facts alone.

<!-- generated: spec-links — do not edit -->
- **Code**: `AgentWriteService#estimate` · `PhysicalSqlGateway#writePlan`
- **Tests**: none
<!-- /generated -->

## 6. Out of scope

- **LLM label filling** (QB-I4). Semantic Layer data upkeep is a separate matter.
- **Typed freezing of the breakdown schema** (Open questions). Direct exposure itself is QB-I9.
- **Migrating or recomputing stored breakdowns**: never done (QB-I8).

## Appendix

### Open questions

- **When the breakdown schema is promoted to typed.** Direct API exposure is decided (QB-I9, for
  hand-off). It travels as untyped JSON; typed freezing is decided separately when external contract
  stability calls for it.
- **The criterion for whether a breakdown fits the question.** Today's checks (QB-I11, `coverage`)
  catch *what was dropped* but pass *what was drawn wrong* (`>=` as `>`, a reversed comparison, a
  Code Mapping name on another code). The judged pair is **question→breakdown**: the reader has no
  SQL and compares the table with their question. Candidate: a discrimination task mixing breakdowns
  of the query that answered the question with ones of a query with a condition removed or a
  comparison reversed, measuring whether readers tell them apart. Our own tampering is the answer, so
  labelling is free, and the hit rate per tampering kind is that defect's severity. No LLM
  discriminator before a human baseline. Undecided: who the reader is; internal staff who read SQL do
  not generalize.

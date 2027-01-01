# SQL Execution — Business Intent

> ID prefix: SX
> Related: `access_shaping.md` (access shaping) · `code_mapping.md` (literals run as written, CM-I13) · `semantic_layer.md` §1.5
> (name resolution) · `sql_eval.md` (format substitution syntax) · `proxy.md` (transport) · `federation.md`
> (statements across sources) · `db_connection.md` (where SX-I10's option is set) · ADRs:
> [`0144`](../adr/0144-execution-without-a-person-gets-a-designated-one.md) (Operator),
> [`0167`](../adr/0167-direct-connections-run-as-the-subject-when-the-connection-says-so.md) (direct enforcement),
> [`ettnq4`](../adr/ettnq4-a-statement-that-is-not-read-only-runs-once-a-person-approves-it.md) (writes on approval),
> [`kbamkg`](../adr/kbamkg-a-write-saved-as-a-data-endpoint-is-approved-when-made-and-confirmed-on-each-call.md) (saved
> writes, the chat card, rows changed),
> [`knwbbb`](../adr/knwbbb-a-saved-write-is-approved-once-when-made-and-each-call-runs-unasked.md) (a saved write's call
> runs unasked)

## 1. Purpose / Why

Statements a conversation made, a person typed in an editor, or registered as Gold all go to the same customer DB,
through several transformations that demand an order among themselves. Each transformation's intent
belongs to its own domain spec. This spec owns **how many there are, in what order, and which statement goes
through which**. Without a place that says so, whoever builds a new execution path applies only the
transformations they know, and **the same statement goes out as a different statement depending on the screen
that runs it.**

## 2. Vocabulary

### States

| State | Meaning |
|---|---|
| Semantic SQL | The statement holds at least one thing the Semantic Layer lays over the DB: a semantic table or semantic column name, or a call `EXPRESSION('name')`. Physical names may be mixed in. |
| Physical SQL | The statement holds none of those, so it runs on its DB as written: physical table and column names. |
| read-only | The text is one statement that changes nothing in the DB, in its session or outside it (SX-C3). |
| write | Any statement that is not read-only: a write, definition, permission or transaction statement, a SELECT with a side effect, several statements, or text that cannot be read. |
| saved write | A write a Data Endpoint holds (SX-C9). PENDING until a person approves it when it is made or edited; ACTIVE once approved. |

### Actions

| Action | Meaning |
|---|---|
| substitute formats | Replace the format fields in the statement (a date fixed at execution time, …) with their value at that time. |
| resolve names | Turn Semantic Layer names (semantic table, semantic column) into physical names, and qualify physical table names, with database and schema. Its first step expands calls of referenceable expressions (`EXPRESSION('name')`) into their bodies. |
| mark encryption | Wrap condition values on encrypted columns in tokens the gateway can open, and send the columns to decrypt with the statement. Only a PROXY connection has a party that receives them (PX-IENC5). |
| shape | Rewrite the statement so only what the execution subject may see remains (`access_shaping.md`). |
| decide source | Decide which connection the statement goes to, and that connection's grammar. Changes no text. |
| execute | Send the statement to the customer DB. |
| refuse | Do not execute; the execution path reports the reason on its own surface (SX-C2). |
| ask | Put a write to a person with its Query Breakdown (QB-C12) and execute it only on their approval (SX-C6); for a saved write, put it to its maker when it is made or edited (SX-C9). |
| roll back | Undo every statement of an approved write's transaction; nothing it did stays (SX-C10). |
| fall back | The failed step passes its input on unchanged, and the statement continues. |
| stop | Do not execute; the fact is recorded where the execution path already shows failures. |
| switch | Change the DB session's identity to the execution subject just before execution. |
| restore | Change the DB session's identity back before execution ends. |

### Other terms

- **Execution path**: the way one request, by a person or the system, takes to send a statement to a customer DB:
  an agent's query tool, the DB editor, the test runner, the review screen, a maintenance batch.
- **Post-processing**: a deterministic transformation that **changes a statement's text** before it goes to the
  DB: substitute formats, resolve names, mark encryption, shape. There are only these four (SX-I1). No step changes
  a literal the statement compares (CM-I13). Decide source is not one.
- **Execution subject**: whose permission the statement runs under. The same axis access shaping narrows by, but
  a statement that skips shaping has a subject too.
- **Operator**: the person who stands as the subject in an execution no person triggered. Who it is and how it is
  chosen belongs to that execution path's domain.
- **Clearance**: what a statement carries to leave for a customer DB: the Query Guard judgment of that statement on
  the DB Source it runs on, or an exemption that states its reason at the place that exempts it (SX-I12).

## 3. Invariants

#### SX-I1 · Four post-processing steps, in a fixed order
- **Applies to**: every statement any execution path sends
- **Rule**: substitute formats · resolve names · mark encryption · shape. An execution path does
  not choose from this list. Mark encryption changes text only on PROXY connections (PX-IENC5): not a choice;
  only that connection has a party that receives it. **The rule fragments shaping splices also get resolve names
  and mark encryption before splicing**, inside shaping, so this order stands (AS-I18). A fragment's names are
  resolved whatever the body's vocabulary: a fragment is in the vocabulary of the rule an admin wrote, not of the body
  (SX-I2 splits bodies). Between resolve names and mark encryption, every path but the DB browser judges the
  statement against the semantic schema and refuses it there when its Version says so (SL-I69); like the read-only
  check (SX-A5) that judgment is no post-processing step, and the `*` it spells out is part of resolve names.
- **Why**: if paths can choose, they do. Each path applied only the layers it needed, so the same Gold went out as
  different statements from the test runner and the review screen. An omission does not fail: the path that
  omits gives **a different result**, not an error.

<!-- generated: spec-links — do not edit -->
- **Code**: `AccessRuleFragments` · `AccessShaper` · `SemanticSqlGateway#rewrite` · `SemanticSqlGateway#toExecutable`
- **Tests**: `SemanticSqlPipelineOrderTest`
<!-- /generated -->

#### SX-I2 · Which steps apply is split only by the statement's vocabulary
- **Applies to**: every statement
- **If all**:
  - the statement is Semantic SQL
- **Then**: substitute formats, resolve names, mark encryption, shape (SX-I1)
- **Otherwise**: (Physical SQL) the same, without resolve names
- **Also**: the split reads the statement's text. Who wrote it, when, and which screen runs it are not grounds for
  it: a person's statement in physical names is Physical SQL. A name that is both a semantic table's name, left empty
  and filled from its physical table, and that table's physical name is Semantic SQL: resolving it reaches that same
  table, qualified with its database and schema, and a schema-less name that another table of the same source also
  matches is refused unless exactly one of them is in the source's default schema (SL-I2 row 1). A write (SX-C6) is
  resolved whatever its vocabulary: semantic and physical names, and names the Semantic Layer does not have, may sit
  in one statement, and only the names the Semantic Layer has change.
- **Why**: resolving names on physical text changes its meaning: a statement written to measure performance
  measures something else, and an admin's collection query on physical tables can point at another table.
  Not resolving Semantic SQL leaves it unable to run at all. Splitting by anything else, such
  as provenance ("stored statements are already validated"), goes silently wrong once that premise breaks. A name
  both readings send to the same table carries no such risk once an ambiguous one is refused rather than guessed.
  A write is the exception because its physical names name the exact target, which resolving keeps, and a physical
  name left unresolved would miss the schema a query of the same table gets (ADR dsbj02).

<!-- generated: spec-links — do not edit -->
- **Code**: `PhysicalSqlGateway#shaped` · `PhysicalSqlGateway#unshaped` · `SemanticSqlGateway`
- **Tests**: `DbBrowseEditorNameResolutionTest` · `PhysicalSqlPipelineTest` · `WriteNameResolutionTest`
<!-- /generated -->

#### SX-I3 · Every post-processing left in the text comes after decide source
- **Applies to**: resolve names and shape, which parse the statement and **print it again**
- **Rule**: the text that remains is always the one post-processed after decide source. **Trap: one resolve names
  runs before decide source, and it must not be moved after it.** The source depends on which tables the statement
  references, so names are resolved once in the default grammar to learn the tables, then the source is decided.
  If that names a grammar other than the default, **resolve names again in that grammar**.
- **Why**: printing with another connection's grammar fails to parse or, worse, parses with another meaning: the
  dialect translation this product does not do.

<!-- generated: spec-links — do not edit -->
- **Code**: `SemanticSqlGateway#rewrite` · `SemanticSqlGateway#shape` · `StatementTargetResolver#resolve`
- **Tests**: `SemanticSqlPipelineOrderTest`
<!-- /generated -->

#### SX-I4 · Shape is last
- **Applies to**: the order of SX-I1
- **Rule**: precisely, **splicing** the fragments is last; the post-processing a fragment gets before splicing
  happens inside shaping (AS-I18). Mark encryption sits right before shape.
- **Why**: resolve names is idempotent (SL-I5 blocks name overlaps at authoring, so a statement
  in physical names always resolves to those tables), so applying them twice changes nothing. Shape is not: it
  applies exactly once (AS-I11), and its output can hold unfilled placeholders and cannot be parsed again (AS-I3).
  Whatever came after it would break. Mark encryption precedes it for the same reason; moreover column permission
  wraps the table in an inline view, dropping the owning table of outer conditions, so after shaping no condition
  on an encrypted column can be found. Mark encryption is not idempotent either (it refuses already wrapped values), so
  stored items keep the text before wrapping (SX-I5).

<!-- generated: spec-links — do not edit -->
- **Code**: `EncWrapper` · `SemanticSqlGateway#encWrap` · `SemanticSqlGateway#toExecutable`
- **Tests**: `SemanticSqlPipelineOrderTest`
<!-- /generated -->

#### SX-I5 · Re-running a stored statement is an execution
- **Applies to**: Gold, saved queries, the definitions a report holds
- **Rule**: running one applies every post-processing again. What a stored item keeps is the text before **shape**,
  after substitute formats and resolve names as they stood at authoring (AS-I12, SE-I46).
- **Why**: the text stops before shape, so the place that runs one is always "a place about to run unshaped text",
  and shaping anew is the only coherent action. Access Rules change meanwhile, and in particular narrow; reusing the
  authoring-time result loses every such change. **The earlier steps are not equally fresh**: the date, the physical
  names were written in at authoring, and applying those steps again leaves them as they are (SX-I4), so a name
  correspondence changed after authoring does not reach a stored item. That
  asymmetry is intended: the stored text runs as-is in a DB tool, and it is read together with the DB Source it ran
  on.

<!-- generated: spec-links — do not edit -->
- **Code**: `DbBrowseService` · `FederationQueryExecutor#executeShapedStreaming` · `SemanticSqlGateway#resolveVersionId`
- **Tests**: `StoredSqlIsPostProcessedOnEveryReexecutionTest`
<!-- /generated -->

#### SX-I6 · A statement that skips shaping says why, where it skips
- **Applies to**: a statement that skips shape because it returns no rows to a person
- **Rule**: the reason is recorded at that place. No execution path stands outside the permission axis without one.
- **Why**: a path that skips permission is easy to make and hard to remove: once it stands, nobody can tell
  intent from omission. Requiring the reason settles that on the spot, and if the path later returns rows to a person,
  the reason turns false first and is seen.

<!-- generated: spec-links — do not edit -->
- **Code**: `PhysicalSqlGateway#unshaped`
- **Tests**: `CodeMappingCollectionServiceTest` · `SqlExecutionPipelineCoverageTest`
<!-- /generated -->

#### SX-I7 · A statement that was not post-processed cannot be executed
- **Applies to**: every execution path
- **Rule**: not because paths remember the rule; there must be no way to hand an unprocessed statement to execution.
- **Why**: "all" and "once" kept by memory drift again with each new path (AS-I12 asks the same). Enforced by a
  list, the list goes stale; enforced by a check, places appear that skip the check.

<!-- generated: spec-links — do not edit -->
- **Code**: `ExecutableSql` · `ExecutableSql#wrapped` · `PhysicalSqlGateway#postProcessWrite` · `SqlExecutor`
- **Tests**: `SqlExecutionPipelineCoverageTest`
<!-- /generated -->

#### SX-I8 · Skipping shape is not having no subject
- **Applies to**: every statement that skips shape
- **Rule**: an undeclared subject is not an absent subject but one nobody chose. The statement still runs under
  some permission, and undeclared, the transport boundary decides it. **On a direct connection the transport
  boundary is quvi-data itself**: delegated, the gateway picks the permission; direct, quvi-data's DB session is that
  place. So on a direct connection, declaring a subject without switching the DB session still executes under the
  connection account's permission (SX-I10).
- **Why**: SX-I6's reason answers *why this statement is not narrowed*. Once written, it looks settled, yet the
  statement still goes out under some permission. Covering both with "outside the permission axis"
  stops anyone asking **what it goes out as**.

<!-- generated: spec-links — do not edit -->
- **Code**: `JdbcSubjectSession#run` · `PhysicalSqlGateway#unshaped` · `SqlExecutor#execute`
- **Tests**: `SqlExecutionPipelineCoverageTest`
<!-- /generated -->

#### SX-I9 · The execution subject is never empty
- **Applies to**: every execution
- **Evaluation**: first matching row, top to bottom

| # | Condition | execute | stop |
|---|---|---|---|
| 1 | a person requested it | yes, as that person | — |
| 2 | no valid Operator stands for it | — | yes; never under another identity |
| 3 | otherwise | yes, as the Operator | — |

- **Why**: an empty place is filled by the deployment, and what that permission reads is managed by hand and
  written nowhere on our side: each time we read more, the deployment must follow, and a mismatch goes unnoticed.
  A person caps **what can be read at that person's permission**, so more execution paths do not widen customer DB
  permission. Replacing an invalid Operator with another identity returns to a subject nobody chose, so it stops.

<!-- generated: spec-links — do not edit -->
- **Code**: `CodeMappingCollectionService` · `DesignatedOperator#rejectionFor` · `PhysicalSqlGateway#unshaped` · `QueryGuardPoolCycleService`
- **Tests**: `CodeMappingCollectionServiceTest` · `PipelineOperatorTest` · `QueryGuardOperatorInvalidMidStepTest` · `ReportAutoRefreshRunStateTest` · `SqlExecutionPipelineCoverageTest`
<!-- /generated -->

#### SX-I10 · A direct connection set to run as the subject never goes out without switching
- **Applies to**: every statement on a direct connection with Execute as subject on. A connection with it off
  changes nothing.
- **Evaluation**: first matching row, top to bottom

| # | Condition | switch | execute |
|---|---|---|---|
| 1 | the subject is empty | — | no: refuse |
| 2 | the subject cannot be made into a role name | — | no: refuse |
| 3 | the switch would not narrow: on MySQL·MariaDB the connection account holds data privileges directly | — | no: refuse |
| 4 | the DB refuses the switch | fails | no: refuse |
| 5 | otherwise | yes; restore before execution ends | yes |

- **Also**: the subject is the person already on the request (SX-I9); transport does not tell requester from
  Operator. Execution never continues under the connection account. A DB session that could not be restored is
  not returned to the pool.
- **Also, for an approved write** (SX-C6): every statement of it executes as the person who approved it.
  - before asking and again before running, a write is refused unless every statement in it is known to keep the
    session's identity and transaction: a data statement, a definition that holds no code, a grant, or `SET` of a
    setting known to be harmless. Statements that execute code (`DO`, `CALL`, `EXECUTE`, `PREPARE`), definitions whose
    body is code (function, procedure, trigger, rule), a call that sets a setting or executes a SQL string
    (`set_config`, `query_to_xml`, `dblink`, …), any other setting, and what cannot be read are refused. Names are
    compared unquoted and without case; an identifier written in escapes (`U&"…"`) is refused.
  - on PostgreSQL the DB is asked who the session is after the switch, after each statement, and once more before the
    commit after the triggers deferred to it have been made to run.
    An answer other than the approver rolls the whole write back. A statement the DB would read as several is not sent.
  - what it cannot see: a function or trigger already in the DB that switches **and** switches back inside one
    statement. The DB's own `EXECUTE` grants hold that (DB-A11). On other dialects only the refusal applies.
- **Why**: SX-I9's cap holds only when the permission really is that person's; going out under the connection
  account names a person with no cap, and what they cannot read the account reads. Continuing on a failed switch
  makes turning it on worse than not: the admin believes it is on, and execution is as before. For a write the refusal
  counts what may run, not what may not: the same switch has no end of spellings (`SET LOCAL "role"`, `set_config`, a
  `DO` block), and one missed writes a row in another employee's name. A text cannot show what a function in the DB
  does, so the DB's own answer before the commit decides. It is per connection, not per path, because the subject is one axis; differing per path, nobody knows
  which path is looser. A DB session left switched in the pool sends the next request under someone else's
  identity. Which connections may turn it on, and refusing the rest when saved, belongs to DB-C6.

<!-- generated: spec-links — do not edit -->
- **Code**: `ExecuteAsSettingService#roleNameFor` · `JdbcSubjectSession#keep` · `JdbcSubjectSession#leavesSubject` · `JdbcSubjectSession#run` · `SqlExecutor` · `WriteBreakdown#controlsSession`
- **Tests**: `ApprovedWriteKeepsTheSubjectSeamIntegrationTest` · `ApprovedWriteKeepsTheSubjectTest` · `BigQueryRefusesExecuteAsTest` · `ExecuteAsSettingServiceTest` · `JdbcSubjectSessionTest` · `QueryGuardMeasurementSubjectSwitchTest`
<!-- /generated -->

#### SX-I11 · A statement a person wrote runs where the tables it reads are; one that spans sources is split, not refused
- **Applies to**: a statement written by a person that no conversation turn ran: Gold and a collection query. Not the
  agent's own statements (FED-I13) and not the DB editor, whose target is the one source the screen picked.
- **Evaluation**: first matching row, top to bottom

| # | Condition | execute |
|---|---|---|
| 1 | its subqueries and CTEs read semantic tables of two or more sources, and every such scope reads one source; **or** they read one source and the statement outside them calls a distribution function the system provides on the substrate (AF-I1) | yes, split into pieces, each on its own source; the outer statement runs in the substrate dialect (TI-I87) |
| 2 | the tables it reads sit on one source | yes, on that source |
| 3 | the tables it reads sit on several sources and cannot be split | no: refuse, with the reason |
| 4 | it reads no semantic table, and the Universe holds one DB source | yes, on that source |
| 5 | otherwise | no: refuse; no default source is picked |

- **Also**: deciding the source changes no text (SX-A6), so it holds for Semantic SQL and Physical SQL alike:
  a semantic table matches by semantic name and by physical table name. What each piece goes through is the path's own: Gold
  pieces resolve names and shape (SX-I2); a collection query's pieces stay physical and run under its Operator (CM-I12).
  Reverse Code Mapping is applied to a split Gold's result and not to a split collection, whose rows are the codes
  themselves.
- **Why**: when each path picked its own source, the same Gold ran on its semantic tables' source while a collection query on
  the same Universe stopped with "cannot decide the source" as soon as the Universe held a second DB source. Splitting
  is the one way a statement over two sources is answered at all; refusing it makes the author work around it.

<!-- generated: spec-links — do not edit -->
- **Code**: `CodeMappingCollectionService#collect` · `FederationSqlRunner#run` · `StatementSourcePlanner#plan`
- **Tests**: `CodeMappingCollectionServiceTest` · `StatementSourcePlannerTest`
<!-- /generated -->

#### SX-I12 · A statement leaves for a customer DB only with a clearance
- **Applies to**: every execution path, at the moment a statement leaves for a customer DB
- **Rule**: execution takes a clearance with the statement, and there is no way to execute without one. The judgment
  stays with the execution path, which knows which text to judge, at which stage, what to measure and how to say
  "blocked"; execution only demands the proof. A judgment clears the statement it judged, or a wrapper that only caps
  or windows that statement, on the DB Source it judged; a clearance presented for another statement or DB Source
  refuses the execution. The exemptions are YJ-Q029's three categories. Query Guard's nightly measurement leaves by a
  separate exit by design: it holds its own small connection pool with a short read timeout and kills a statement past
  the cap, neither of which the shared execution can do without cutting other people's statements; it is Query
  Guard's own measurement, so it is exempt. A Pipeline's create, load, swap and drop on its target leave by a second
  separate exit by design: they hold one connection and one transaction across many statements, which the shared
  execution does not hand out. That exit takes an exemption stated at each call and no judgment: what leaves by it is
  writes a person approved (DP-A1), the row counts a load compares before its swap, and the probe that asks whether a
  target table is there, which reads no row. A Pipeline's read of a Stream's cursor and the row counts the Pipeline
  Objects list shows scan a table, so they take the shared execution with a judgment.
- **See**: YJ-Q029 · SX-I6 · SX-I7 · DP-A1
- **Why**: placed per feature, every new execution path is a silent hole seen only after an incident (YJ-Q029), and a
  rule kept by memory drifts again with each new path (SX-I7). Moving the judgment into execution would turn each
  path's choices into arguments and change what each path does, so execution checks only that a choice was made.
  An exemption that says why where it is taken tells intent from omission on the spot (as SX-I6 does for shaping).

<!-- generated: spec-links — do not edit -->
- **Code**: `ExecutionClearance` · `Exemption` · `PipelineTargetConnection#inTarget` · `QueryGuardGateService#admit` · `SqlExecutor`
- **Tests**: `ExecutionClearanceTest`
<!-- /generated -->

## 4. Contracts

### 4.1 Execution request

#### SX-C1 · A request carries the statement, whether it is Semantic SQL, and its subject
- **Applies to**: every execution request
- **If all**:
  - the statement is Semantic SQL, or Physical SQL that returns rows to a person (SX-A2)
- **Then**: shape with the request's subject (SX-I9)
- **Otherwise**: the statement is Physical SQL that skips shape (SX-I6): the subject changes no text and passes
  unchanged to the transport boundary: to the gateway when delegated, to switch on a direct connection with Execute
  as subject on (SX-I10, which covers shaped statements too)
- **Also**: the requester **does not choose post-processing**; declaring Semantic SQL or Physical SQL fixes what applies (SX-I2).
- **Why**: a request that could choose steps would reopen SX-I1.

<!-- generated: spec-links — do not edit -->
- **Code**: `SemanticSqlGateway#shape` · `SemanticSqlRequest`
- **Tests**: none
<!-- /generated -->

### 4.2 Execution refusal

#### SX-C2 · No failure passes silently; only permission and source failures refuse
- **When**: a post-processing step or decide source fails
- **Evaluation**: first matching row, top to bottom

| # | Condition | refuse | fall back |
|---|---|---|---|
| 1 | a rule that must apply could not be put in, or the statement names a column outside the visible range (AS-I7, AS-I13) | yes | — |
| 2 | a direct connection set to run as the subject could not switch to it (SX-I10) | yes | — |
| 3 | an expression call cannot be expanded (SL-I26) | yes | — |
| 4 | decide source fails | yes | — |
| 5 | mark encryption fails | decide: yes (PX-IENC3) / — | decide: — / yes |
| 6 | no Version is named and the connection's Universe has no active main (CM-A14) | yes | — |
| 7 | otherwise | — | yes |

- **Also**: a refusal is reported in the path's own way, tool response or screen text; its reason is never swallowed.
- **Why**: rows 1–2 cannot keep the permission. Falling back keeps a deployment without a Semantic Layer
  executing. Decide source refuses because a name left unresolved gets "does not exist" from the DB, but a
  statement sent to another source silently reads other data.
  Row 6 refuses because a Universe without an active main is itself a broken deployment (CM-C5): passing its
  statements on would hide that from admins behind results that look normal.

<!-- generated: spec-links — do not edit -->
- **Code**: `AccessShapingService#shape` · `JdbcSubjectSession` · `SemanticSqlGateway#encWrap` · `SemanticSqlGateway#resolveVersionId` · `StatementTargetResolver#resolve`
- **Tests**: `AccessShapingServiceFailClosedTest` · `FederationSqlRunnerTest` · `JdbcSubjectSessionTest` · `MissingMainVersionIsAnExplicitErrorTest` · `NoActiveMainRefusesPhysicalSqlTest` · `ReportRefusalReasonTest` · `SemanticSqlPipelineOrderTest`
<!-- /generated -->

### 4.3 Read-only check

#### SX-C3 · Only a read-only statement executes unasked
- **When**: an execution path is about to send a statement to the DB
- **Evaluation**: first matching row, top to bottom

| # | Condition | execute |
|---|---|---|
| 1 | the statement cannot be read, or it holds more than one statement | no: a write, SX-C6 |
| 2 | a write, definition, permission or transaction statement, or not a query | no: a write, SX-C6 |
| 3 | any SELECT holds a locking clause (`FOR UPDATE`, `FOR SHARE`, …) or a locking table hint (T-SQL `WITH (UPDLOCK)`, `XLOCK`, `HOLDLOCK`, `TABLOCK` and the like; Sybase `HOLDLOCK`). Only declarations that it does not lock (`FOR READ ONLY`, `WITH (NOLOCK)`, `READPAST` and the like) are exempt; an unknown lock counts as a lock | no: a write, SX-C6 |
| 4 | MySQL or MariaDB dialect, and the statement holds an executable comment (`/*! … */`, `/*M! … */`); the DB runs its inside while the check reads a comment, so it is a write unread | no: a write, SX-C6 |
| 5 | it calls a function of SX-C5 | no: a write, SX-C6 |
| 6 | otherwise | yes: it is read-only |

- **Also**:
  - the reason a row gives is kept with the write: SX-C6 shows it to the person and AU-C9 records it.
  - what the check cannot see, the deployment's DB account stops. A user-defined function shows no side effect by name
    and reads as read-only; the last layer is the connection account's grants, whether or not its DB Source allows
    writes (DB-C10).
- **Why**: a statement the check cannot judge is never read-only, so it never runs unasked.

<!-- generated: spec-links — do not edit -->
- **Code**: `SqlCompiler#compile` · `SqlCompiler#hasExecutableComment` · `SqlCompiler#locksRows` · `SqlReadOnlyGuard#check`
- **Tests**: `AstNodesTest` · `QueryGuardInjectionReadOnlyGuardTest` · `ReadOnlyVerdictTellsAWriteFromUnjudgedTest` · `SemanticSqlPipelineOrderTest` · `SqlCompilerTest` · `SqlReadOnlyGuardTest`
<!-- /generated -->

#### SX-C5 · Built-in functions that change something even inside a SELECT
- **Applies to**: SX-C3 row 5, with or without a qualifier (`pg_catalog.`)
- **Rule**:

  | DB | Function | What it changes |
  |---|---|---|
  | PostgreSQL | `nextval`·`setval` | sequence value |
  | | `pg_terminate_backend`·`pg_cancel_backend` | ends another session or query |
  | | `set_config` | session setting; stays on the connection back in the pool |
  | | `pg_advisory_*`·`pg_try_advisory_*` | advisory lock; session-level ones stay on the pooled connection |
  | | `dblink`·`dblink_exec`·`dblink_connect(_u)`·`dblink_send_query` | runs any statement on another DB |
  | | `lo_import`·`lo_export`·`lo_unlink`·`lo_create`·`lo_creat`·`lo_from_bytea`·`lo_put` | large objects, server files |
  | | `pg_notify` | notifies another session |
  | | `pg_reload_conf`·`pg_rotate_logfile`·`pg_switch_wal`·backup·recovery·replication slot·replication origin·`pg_stat_reset*`·`pg_file_*` | server config, logs, WAL, replication, statistics, files |
  | | `query_to_xml*`·`ts_stat`·`ts_rewrite` | runs a SQL string; the gate cannot see inside it |
  | | `table_to_xml*`·`schema_to_xml*`·`database_to_xml*`·`cursor_to_xml*` | reads tables the statement does not name in a table place, so no Access Rule reaches them |
  | | `pg_read_file`·`pg_read_binary_file`·`pg_ls_*`·`pg_stat_file` | reads server files and directories |
  | | `lowrite`·`lo_open`·`pg_logical_emit_message`·`pg_stat_statements_reset`·`pg_export_snapshot`·`pg_log_backend_memory_contexts` | large object data, WAL, statistics, snapshot, log |
  | | `brin_summarize_*`·`brin_desummarize_range`·`gin_clean_pending_list`·`pg_import_system_collations` | indexes, catalog |
  | | `http`·`http_get`·`http_post`·`http_put`·`http_patch`·`http_delete`·`http_head` (pgsql-http, and pg_net's `net.http_*`) | the DB server sends an HTTP request out |
  | MySQL·MariaDB | `GET_LOCK`·`RELEASE_LOCK`·`RELEASE_ALL_LOCKS` | named lock; lasts until the connection ends, and the release call frees one the session holds |
  | | `MASTER_POS_WAIT`·`SOURCE_POS_WAIT` | blocks on replication state |
  | | `LOAD_FILE` | reads a server file |
  | | `NEXTVAL`·`SETVAL` | sequence value (MariaDB) |
  | Oracle·Tibero | `seq.NEXTVAL` (Snowflake too) | sequence value |
  | | `DBMS_PIPE.SEND_MESSAGE`·`DBMS_PIPE.RECEIVE_MESSAGE` | pipe shared with another session |
  | | `DBMS_LOCK.REQUEST`·`DBMS_LOCK.CONVERT` | user lock; stays on the session |
  | | `UTL_HTTP.*`·`UTL_INADDR.*`·`UTL_TCP.*`·`UTL_SMTP.*`·`UTL_MAIL.*`·`DBMS_LDAP.*`·`HTTPURITYPE` | the DB server sends requests out (HTTP, DNS lookup, TCP, mail, LDAP) |
  | | `UTL_FILE.*` | reads or writes server files |
  | | `DBMS_XMLGEN.*`·`DBMS_XMLQUERY.*`·`DBMS_SQL.*` | runs a SQL string; the gate cannot see inside it |
  | SQL Server | `OPENQUERY`·`OPENROWSET`·`OPENDATASOURCE` | runs any statement on a linked server |
  | | `fn_xe_file_target_read_file`·`fn_get_audit_file`·`fn_trace_gettable` | reads server-side event, audit and trace files |
  | SAP IQ | `seq.NEXTVAL` | sequence value |
  | | `READ_CLIENT_FILE`·`WRITE_CLIENT_FILE` | reads or writes a file on the client side |
  | CUBRID | `serial.NEXTVAL`·`serial.NEXT_VALUE`·`SERIAL_NEXT_VALUE` | serial value |
  | ClickHouse | `url`·`remote`·`file`·`s3`·`hdfs`·`mysql`·`postgresql`·`mongodb`·`jdbc`·`odbc`·`executable`·`executablePool`·lake (`iceberg*`·`deltaLake*`·`hudi*`·`paimon*`) and `...Cluster` table functions | the DB server reads a URL, a server file or another DB, or runs a program |
  | | `cluster`·`clusterAllReplicas` | sends the query to other nodes |
  | Db2 | `seq.NEXTVAL` | sequence value |
  | | `UTL_FILE.*`·`UTL_DIR.*`·`UTL_SMTP.*`·`UTL_MAIL.*`·`DBMS_PIPE.*`·`DBMS_ALERT.*`·`DBMS_SQL.*`·`DBMS_JOB.*`·`SYSPROC.ADMIN_CMD` | server files, mail, pipes shared with another session, dynamic SQL, jobs |
  | DuckDB | `read_*`·`parquet_*`·`glob`·`sniff_csv`·`iceberg_*`·`delta_scan`·`sqlite_scan`·`postgres_*`·`mysql_*` | reads a file, a URL or another DB from the process the SQL runs in |
  | | `query`·`query_table` | runs a SQL string; the gate cannot see inside it |
  | | `getenv`·`duckdb_secrets`·`duckdb_settings`·`current_setting` | reads the process environment, registered secrets and settings |
  | SQLite | `load_extension`·`fts3_tokenizer`·`readfile`·`writefile` | loads native code, reads or writes a file |
  | Snowflake | `SYSTEM$CANCEL_QUERY`·`SYSTEM$CANCEL_ALL_QUERIES`·`SYSTEM$ABORT_SESSION`·`SYSTEM$ABORT_TRANSACTION` | ends other queries, sessions or transactions |
  | | `SYSTEM$SEND_EMAIL`·`SYSTEM$SET_SPAN_ATTRIBUTES` | sends mail, writes trace data |
  | | `SYSTEM$PIPE_FORCE_RESUME`·`SYSTEM$ENABLE_BEHAVIOR_CHANGE_BUNDLE`·`SYSTEM$DISABLE_BEHAVIOR_CHANGE_BUNDLE`·`SYSTEM$LOG`·`SYSTEM$LOG_*` | resumes a pipe, changes an account setting, writes the event log |
  | Databricks | `read_*` (`read_files`·`read_kafka`…)·`http_request`·`remote_query` | the server reads a URL, bucket or stream, sends an HTTP request, or runs a SQL string on another DB |
  | | `secret`·`reflect`·`try_reflect`·`java_method` | returns a secret value, or calls a static Java method |
  | | a file-format name (`delta`·`parquet`·`csv`·`json`·`text`·`orc`·`avro`·`binaryfile`) in the schema place of a two-part table name, as in ``delta.`s3://b/x` `` | reads a file by path, the same as `read_files` |
  | BigQuery | `EXTERNAL_QUERY` | runs a SQL string on another connection; the gate cannot see inside it |

- **Why**: each changes something inside a SELECT, or reaches a file, a secret, a table or a SQL string that the check cannot
  see. A function that runs a SQL string would carry a blocked name past the check, so it is blocked itself. Functions that only spend time without locking (`SLEEP`,
  `pg_sleep`) change nothing and are not listed; the execution time cap bounds time.

<!-- generated: spec-links — do not edit -->
- **Code**: `SqlCompiler#NEXTVAL_PSEUDO_COLUMN` · `SqlCompiler#SIDE_EFFECT_FUNCTIONS` · `SqlCompiler#sideEffectCall`
- **Tests**: `SqlCompilerTest`
<!-- /generated -->

#### SX-C6 · A write executes only when a person approves it
- **When**: SX-C3 sends a write to execution
- **Evaluation**: first matching row, top to bottom

| # | Condition | refuse | ask |
|---|---|---|---|
| 1 | the execution path is neither `ExecuteSql` nor a saved write (SX-C9), **or** its DB Source has writes off (DB-C10) | yes, with SX-C3's reason; writes off also says that writes are off on that DB Source and that a System Admin turns them on (DB-C10) | — |
| 2 | it calls `EXPRESSION()`, **or** resolve names refuses it (a schema-less table name that matches two tables, SL-I2 row 1) | yes: an Expression is computed and cannot be written | — |
| 3 | the tables it touches sit on more than one DB Source (SX-A7) | yes | — |
| 4 | a table it touches, read or written, has an Access Rule, Masking or Encryption / Decryption Key Name in any Universe, except a `deny` rule and a conditional `column` rule, which are judged for this requester instead, and a `where` rule the write can be held to (below); **or** the tables it touches cannot all be read and any table of its DB Source has one; **or** a `deny` rule on a table it touches is not true for this requester; **or** it uses a column a conditional `column` rule hides from this requester, or cannot be read well enough to tell | yes | — |
| 5 | no person can be asked where it was called: an MCP client without form elicitation (MSF-C8 row 1), a console conversation turn no person opened (a turn with no screen for cards); **or** it comes through an MCP connection that reads a Branch (MSF-ID16), even as a person's approved answer | yes: nothing executes unasked, and the Audit Log line is a refusal, never an ask (AU-C9); a Pipeline's run is not a write sent here (DP-A1) | — |
| 6 | otherwise | — | yes |

- **Also**:
  - asking shows the Query Breakdown of the write (QB-C12), its effects outside the DB, permission changes and
    unexplained parts first, and the SQL_BRIEF summary when that node answers (QB-A5). Every write is asked; no
    approval carries to another statement, except a saved write's approval, which carries to every call of it (SX-C9).
  - a person is asked where the call came from: the operator tools' confirmation card (MSF-C16), the MCP client's form
    elicitation (MSF-C8), and in a person's chat a confirmation card at the end of the agent's answer. The chat
    card carries the call back when pressed; only the person of that conversation may press it, and the press is
    judged again from row 1. A card is not stored, so a conversation opened again shows none.
  - the write executes only when the person approves, as that person (SX-I9 row 1), and nothing executes when they
    decline. Its post-processing is substitute formats, then resolve names, then the DB Source's schema on a table name
    still written without one where its dialect sets no session default schema (DB-C7). Resolve names turns semantic
    table and column names into physical ones and qualifies the tables the Semantic Layer has; a name it does not have
    (a table or column the statement creates) is left as written. Row 4 leaves nothing to mark or shape but a `where` rule, which is
    added after asking and is not shown. Asking, row 4 and execution all see that one statement.
  - row 4 judges `deny` and conditional `column` rules (AS-I15, AS-I20) on a write as it does on a read: their
    conditions read Request Attributes only, so no statement is rewritten. The Request Attributes are the ones of the
    call being judged — a saved write's call is judged with its caller's, never its maker's (SX-C9). A `deny` rule
    refuses the write whose condition is not true, **or** that no value can fill. A hidden column refuses the write
    that names it anywhere — target, value or condition — that expands it without naming it (`*`, `t.*`, an INSERT with
    no column list, MERGE `SET *`), or that cannot be read; `COUNT(*)` reads no column value. Columns are matched by
    name, so a same-named column of another table counts. The refusal answers at the column-permission grade
    (`access_column_denied`, AS-I14) and names no table that a `deny` rule closed (AS-I16). A `relation` or
    unconditional `column` rule still refuses the write.
  - a write on a table with a `where` rule is held to the rows its person may see. The rule is the one a read of that
    table gets, with this call's Request Attributes. UPDATE and DELETE get it beside their own condition, so a row
    outside it is not touched; every row an INSERT or UPDATE leaves must satisfy it, **or** the whole write rolls
    back. It is held only as a plain INSERT, UPDATE or DELETE of that one table on a direct PostgreSQL connection: no
    alias, `FROM`, `USING`, `WITH`, `RETURNING` or `ON CONFLICT`, the table read nowhere else in the statement **or** by the rule itself, every
    touched table known, every value of the rule filled. Any other write on it is refused, and so is one whose rule
    differs between live versions **or** is BEST_EFFORT. Asking says the write is held to the person's rows and
    gives no scale.
  - several statements execute in one transaction: all commit **or** none does. A dialect that commits a definition on
    its own cannot roll that part back, and asking says so.
  - a write that holds a transaction statement (`COMMIT`, `ROLLBACK`, `BEGIN`, `START TRANSACTION`, `SAVEPOINT`, …) is
    refused before asking and again before running: it would commit or undo the part before it on its own and break
    all-or-none.
  - where Execute as subject is on, so is a write that could execute as anyone but its approver (SX-I10).
  - the approval is the statement's clearance (YJ-Q029); the DB Source's execution time cap still applies, and so does
    its result row cap, on the rows the write changes (SX-C10).
- **See**: AU-C9 (what is recorded) · MSF-C8 · MSF-C16 · SX-C9 · SX-C10
- **Why**: the person who knows the intent stands before each write, and an approval that disappears where no one can be
  asked would be no control at all. Shaping assumes a SELECT: unshaped, a write deletes rows its person cannot see, **or**
  copies fenced rows into a table no rule covers, so a fenced table is refused rather than written. A plain
  write can carry a row rule as a read does, and only that shape is let through: one held wrongly changes rows its
  person cannot see, and nobody notices (ADR 6690dj). A `deny` and a
  conditional `column` rule need no shaping, so the people the IdP's groups let in can write a table the rest cannot,
  and quvi-data stays the one door to the DB for tables with per-person access. A write's target must
  be the exact physical table: resolving a name gives exactly that, and a name the Semantic Layer does not have, as a
  definition's, stays as written (ADR dsbj02). Where the session has no default schema, an unqualified name would
  reach the connection account's own schema, not the DB Source's that reads reach. A writes-off refusal names the switch because SX-C3's reason alone reads as if no write could ever run, and
  neither the agent nor the person would know whom to ask. quvi-data's judgment is not the boundary; the account's grants
  are (ADR ettnq4). A line that says "asked" where nobody could be asked would make the record lie, so a caller that
  cannot ask is refused before anything is asked; the chat gained a card so that a person's own chat can ask (ADR
  kbamkg).

<!-- generated: spec-links — do not edit -->
- **Code**: `AgentWriteService#judge` · `AgentWriteService#recognize` · `AgentWriteService#respond` · `ChatWriteCardService` · `ExecuteSqlHandler` · `ExecuteSqlState#approvesWrite` · `ExecuteSqlState#canAskPerson` · `JdbcDialectConfig#qualifiesSchemaInSql` · `McpDataAgentState#canAskPerson` · `McpPersonReach` · `PhysicalSqlGateway#approvedWrite` · `PhysicalSqlGateway#postProcessWrite` · `PhysicalSqlGateway#writePlan` · `SqlAnalysisService#resolveWriteNames` · `SqlExecutor#executeWrites` · `SqlReadOnlyGuard#check` · `WriteAccessJudge#judge` · `WriteFenceLocator#locate` · `WriteRowRules#hold` · `WriteSchemaQualifier#qualify`
- **Tests**: `ABranchConnectionReadsThatBranchTest` · `AgentWriteServiceTest` · `ApprovedWriteRunsInOneTransactionTest` · `ExecuteSqlAsksBeforeAWriteTest` · `WriteAccessJudgeTest` · `WriteFenceLocatorTest` · `WriteNameResolutionTest` · `WriteRowRulesTest` · `WriteSchemaQualifierTest` · `WriteStaysWithinRowRulesSeamIntegrationTest`
<!-- /generated -->

#### SX-C9 · A saved write is approved when it is made, and each call runs it as the caller
- **When**: a Data Endpoint holding a write is made or edited (MSF-IR10), or called — `CallDataEndpoint`, the endpoint's
  own tool (MSF-IR9), a report's `quvi.write` (CR-C41)
- **Evaluation**: first matching row, top to bottom

| # | Condition | refuse | ask | execute |
|---|---|---|---|---|
| 2 | made or edited by a person who holds neither the Universe Admin nor the System Admin role | yes: only those roles make a saved write; nothing is kept | — | no |
| 3 | made or edited, and SX-C6 rows 1–5 refuse it | yes: nothing is kept | — | no |
| 4 | made or edited | — | yes: the Query Breakdown, SQL_BRIEF and scale as SX-C6 asks, with its declared parameters and its DB Source's result row cap; it waits PENDING | no |
| 5 | called by a person MSF-IR2 does not let call it | yes, as an unknown endpoint (MSF-IR2) | — | no |
| 6 | called while its owner holds neither the Universe Admin nor the System Admin role | yes: its owner no longer stands behind the write | — | no |
| 7 | called while PENDING | yes | — | no |
| 8 | called with a value its declaration refuses (CR-I4) | yes | — | no |
| 9 | called, and SX-C6 rows 1–4 refuse it on this call | yes | — | no |
| 10 | otherwise | — | — | yes, at once, as the caller |

- **Also**:
  - asking a made or edited one goes through its maker's own way to ask, as SX-C6 says; with no person to ask, nothing is
    kept (row 3).
  - a call asks no one, on any channel — MCP, the chat, a report's `quvi.write`: the approval given when it was made
    stands for every call, so SX-C6 row 5 does not judge a call.
  - approving a PENDING one judges it again from SX-C6 row 1, runs nothing, makes it ACTIVE and keeps who approved and
    when. Only its maker approves it, and only while they hold one of those roles. A question asked about one definition does not approve another that an edit put
    in its place: editing makes it PENDING again and asks again.
  - declining a PENDING one deletes it, and so does no approval within 30 minutes of it becoming PENDING (the life of an
    MCP question, MSF-C8); a removed one is gone the next time its maker's endpoints are read or saved.
  - a call executes as SX-C6 does after an approval (one transaction, the clearance of YJ-Q029, the result row cap of
    SX-C10) and returns the rows each statement changed.
  - a saved write is never a report dataset: a document embeds it without rows, and a dataset read never runs it.
- **See**: SX-C6 · SX-C10 · MSF-IR10 · CR-C41 · AU-C9
- **Why**: the review that matters is of the statement, and it is done when the statement is saved, by an operator who
  sees its Query Breakdown. What a call adds is the values, which their declaration bounds (CR-I4), and the caller, who
  is authenticated and runs under their own permissions; a question on every run told the person pressing nothing they
  did not know, and made a Data Endpoint unusable as an app's write path (ADR knwbbb). Who may make one is a role, not a
  share: a saved write is called by the people it is shared to (MSF-IR2), so the person standing behind the statement is
  one the deployment made an operator (ADR vaaem8), and losing that role stops the calls rather than leaving a write
  nobody holds.

<!-- generated: spec-links — do not edit -->
- **Code**: `AgentWriteService#refusal` · `McpDataEndpointService#approveCreate` · `McpDataEndpointService#callWrite` · `McpDataEndpointService#declineCreate` · `McpDataEndpointService#dropExpiredPending` · `McpDataEndpointService#operator` · `McpDataEndpointService#requireCallableWrite` · `McpDataEndpointService#saveWrite` · `McpDataEndpointStore#markPendingWrite`
- **Tests**: `DataEndpointWriteIsApprovedOnceAndCalledUnaskedTest`
<!-- /generated -->

### 4.4 Display trail

#### SX-C7 · A statement rule refuses the statement as written
- **When**: an execution path is about to send a statement a person or an agent wrote to a DB Source that has a statement rule on (DB-C11)
- **Evaluation**: first matching row, top to bottom

| # | Condition | refuse |
|---|---|---|
| 1 | the statement cannot be read | no: the rules are not judged; SX-C3 decides it as it does without rules |
| 2 | the statement breaks a rule that is on for the DB Source it runs on | yes: nothing runs, and the reason names the rule and tells how to rewrite it |
| 3 | otherwise | no: the statement goes on |

- **Also**:
  - a rule judges the text as written, before resolve names. Once names are resolved a `*` is already a column list, so a later judgment could never see it.
  - it holds on every execution path that runs a statement a person or an agent wrote: an agent's query tool, a saved statement or report run again, a Gold SQL run, a collection query (each piece of a split one on its own source), a Document Query read, the DB editor. A path with no DB Source in hand does not judge.
  - a write is judged as a query is, statement by statement, with the reading its Query Breakdown uses (QB-C12): a SELECT inside an INSERT, a definition or one of several statements counts. A part that reading keeps as raw text is not judged (row 1); the rest is.
  - a statement the product wrote itself (a table preview, profiling, probes) is not judged: no one wrote a column list for it to break.
  - `select-star`: the output list of any SELECT in the statement holds `*` or `t.*`, a subquery and a CTE included. A SELECT directly under `EXISTS` returns no column and is not judged. `COUNT(*)` is not judged: it expands no column.
  - a refusal is a refusal of the statement, never a write: SX-C6 does not ask.
- **See**: DB-C11 · SX-C3
- **Why**: the Semantic Layer lets an agent write `*` and expands it into every column the Universe includes (SL-I3), so a statement that reads more than anyone chose runs without any error. A requirement that bans it must refuse it where the agent can still list the columns it needs, and a deterministic check on the parsed statement does not lean on a model.

<!-- generated: spec-links — do not edit -->
- **Code**: `SemanticSqlGateway#rewrite` · `StatementRule` · `StatementRules#check`
- **Tests**: `CodeMappingCollectionStatementRuleTest` · `DocumentQueryReadStatementRuleTest` · `StatementRuleJudgesPersonWrittenPhysicalStatementsTest` · `StatementRuleRefusesTheStatementAsWrittenTest` · `StatementRulesTest`
<!-- /generated -->

#### SX-C4 · The transformations a statement went through are kept as a list
- **Applies to**: every executed statement
- **Rule**: the execution path can show the list back. It plays no part in any judgment.
- **Why**: to show the text a person wrote as is, while still saying what became what in execution.

<!-- generated: spec-links — do not edit -->
- **Code**: `ExecutionRewrite` · `SemanticSqlGateway#toExecutable`
- **Tests**: `ApprovedWriteKeepsItsRewritesTest` · `OutsideSemanticSchemaRefusalTest` · `ShapedStreamKeepsRewritesTest`
<!-- /generated -->

### 4.5 Result row cap

#### SX-C8 · A result over the DB Source's result row cap is refused whole
- **When**: a statement is read from a DB Source that has a result row cap (DB-C12)
- **Evaluation**: first matching row, top to bottom

| # | Condition | refuse |
|---|---|---|
| 1 | the product wrote the statement itself (a table preview or table export, profiling, probes, a rule-value read) | no: not judged |
| 2 | the statement's rows do not come back as a result (a Document Query read, a collection query) | no: not judged |
| 3 | the result holds more rows than the cap | yes: no row of it is handed on, and the reason names the cap and tells how to narrow the statement |
| 4 | otherwise | no: the rows go on |

- **Also**:
  - the count is the result's whole row count, not the rows a page shows: a read of one page counts on past the page
    up to the row after the cap. A source that knows the total before the first row (BigQuery, Salesforce) is refused
    before any row arrives; a cursor stops at the row after the cap.
  - every execution is judged again: a reread page outside the keep window (NR-I17), a download, a saved statement
    or report run again, a Data Endpoint call. The rows may have grown since the first run.
  - a refusal hands on no row. A path that cannot take back rows it already sent (a file download) counts the result
    first and only then sends it, so the statement runs twice.
  - over delegated transport the row limit sent inside the SQL is raised to the row after the cap, so up to that many
    rows are held in heap: the gateway builds whole results (NR-I5).
  - a source that returned only the leading rows and said so (PX-C14) is judged on the rows received: it is over the
    cap once the rows received reach it.
  - in a federated statement each piece is judged on the rows it reads out of its own DB Source: the cap bounds what
    quvi-data reads out of a DB Source for a statement, not the rows of the joined answer.
  - a refusal is not truncation (NR-I5): quvi-data never shows the leading rows of a result it refused.
- **See**: DB-C12 · NR-I5 · SX-C7
- **Why**: a requirement that a result past N rows "must not be output at all" asks for a refusal, not a cut. A cut
  shows the leading rows as if they were the whole result (NR-I5). Judging where rows leave the source is the one
  place every door passes; judging at each door would miss the door nobody remembered. A statement the product writes
  for itself reads one window of a table that is large by nature, so judging it would refuse a preview for the
  table's size, not for anything a person asked.

<!-- generated: spec-links — do not edit -->
- **Code**: `BigQueryService#drainAll` · `DbBrowseService#requireUnderRowCap` · `DbBrowseService#sqlCapRows` · `ExecutableSql#authored` · `ResultRowCap` · `SalesforceService#streamBounded` · `SqlExecutor#drainBounded` · `SqlExecutor#executeStreaming` · `SqlExecutor#streamBounded`
- **Tests**: `DbBrowseResultRowCapH2Test` · `Nl2sqlResultRowsServiceTest` · `ResultRowCapRefusesWholeResultTest`
<!-- /generated -->

#### SX-C10 · The rows an approved write changes are held to the result row cap
- **When**: an approved write executes on a DB Source that has a result row cap (DB-C12) — from `ExecuteSql` or a saved
  write (SX-C6, SX-C9)
- **If all**:
  - the rows its statements changed so far, added in order, pass the cap
- **Then**: roll back at the statement that passed it; nothing it did stays, and the reason names the cap, the rows
  changed, and tells how to narrow the statement or split the change
- **Otherwise**: nothing happens here; the write commits as SX-C6 says
- **Also**:
  - the count is what the engine reports for each statement; one that reports none counts as none.
  - a dialect that commits a definition on its own cannot undo that part (SX-C6), and the reason says so.
- **See**: SX-C8 · DB-C12
- **Why**: one number on a DB Source answers every door to that database (DB-C12); a write that changes more rows than
  a database may hand out is held to the same bound, and rolling back whole keeps all-or-none (ADR kbamkg).

<!-- generated: spec-links — do not edit -->
- **Code**: `AgentWriteService#failedMessage` · `SqlExecutor#executeWrites` · `SqlExecutor#inOneTransaction` · `WriteErrorKind#of`
- **Tests**: `AgentWriteServiceTest` · `ApprovedWriteRowsChangedCapTest` · `WriteStaysWithinRowRulesSeamIntegrationTest`
<!-- /generated -->

## 5. Intended asymmetries / exceptions (false-positive guard)

#### SX-A1 · Names may be resolved more than once; shape only once
- **Applies to**: layers of one pipeline whose idempotence differs
- **Rule**: resolve names may apply more than once; shape applies exactly once.
- **Why**: SX-I4.

<!-- generated: spec-links — do not edit -->
- **Code**: `SemanticSqlGateway#rewrite` · `SemanticSqlGateway#toExecutable`
- **Tests**: `StoredSqlIsPostProcessedOnEveryReexecutionTest`
<!-- /generated -->

#### SX-A2 · Physical SQL skips the Semantic Layer yet goes to the same DB
- **Applies to**: Physical SQL
- **Rule**: it skips resolve names only because it holds nothing to resolve. Every other step
  applies as to Semantic SQL: mark encryption, and shape with its subject. Skipping shape is the exception SX-I6 grants
  to statements that return no rows to a person, for Semantic SQL and Physical SQL alike.
- **Why**: Access Rules bind physical tables, so a lighter path for Physical SQL would be a way around them: write an
  answer's statement in physical names without the condition a rule added, run it in the DB editor, and read the
  rows the rule hides. Shaping again on every run closes that (SX-I2, SX-I6).

<!-- generated: spec-links — do not edit -->
- **Code**: `PhysicalSqlGateway#shaped` · `PhysicalSqlGateway#unshaped`
- **Tests**: `PhysicalSqlPipelineTest` · `SemanticSqlPipelineOrderTest` · `SqlExecutionPipelineCoverageTest`
<!-- /generated -->

#### SX-A3 · One subject narrows the text, switches the DB session, or is only passed on
- **Applies to**: the execution subject's three uses
- **Rule**: on one path the subject changes the text (shape), on one the DB session instead (switch), and on one
  neither: it is passed past the transport boundary. Shape and switch can both be on for one
  connection, unaware of each other.
- **Why**: SX-I8, SX-I10. Shaping is quvi-data putting conditions in the statement; switching is a direct connection's
  transport boundary doing what the gateway does; passing the subject leaves that work beyond the boundary. Same
  destination, different means.

<!-- generated: spec-links — do not edit -->
- **Code**: `AccessShapingService` · `JdbcSubjectSession#run` · `SqlExecutor`
- **Tests**: none
<!-- /generated -->

#### SX-A4 · With Execute as subject on, schema lookup still uses the connection account
- **Applies to**: a direct connection with Execute as subject on
- **Rule**: only execution goes out as the subject.
- **Why**: schema lookup returns no data and is outside this pipeline (§6), and the catalog the connection account
  sees is the material of Semantic Layer authoring, so splitting it per person splits authoring.

<!-- generated: spec-links — do not edit -->
- **Code**: `AbstractJdbcIntrospectionStrategy` · `SqlExecutor#asSubject`
- **Tests**: none
<!-- /generated -->

#### SX-A5 · The read-only and single-statement check is not post-processing
- **Applies to**: SX-C3
- **Rule**: it changes no text and only decides whether a statement runs unasked, so it applies on every execution
  path whatever the vocabulary.
- **Why**: SX-I2 splits only steps that change text.

<!-- generated: spec-links — do not edit -->
- **Code**: `PhysicalSqlGateway#verdictFor` · `SemanticSqlGateway#toExecutable` · `SqlReadOnlyGuard`
- **Tests**: `QueryGuardInjectionReadOnlyGuardTest` · `SemanticSqlPipelineOrderTest`
<!-- /generated -->

#### SX-A6 · Decide source changes no text yet lives in this domain
- **Applies to**: decide source
- **Rule**: it is not post-processing, but it is post-processing's premise, so it stands here (SX-I3).
- **Why**: SX-I3.

<!-- generated: spec-links — do not edit -->
- **Code**: `SemanticSqlGateway#rewrite` · `SqlSourceRouter`
- **Tests**: `StatementSourcePlannerTest`
<!-- /generated -->

#### SX-A7 · A write is never split across sources
- **Applies to**: a write (SX-C6) beside SX-I11 and FED-I13
- **Rule**: a write runs whole on its one DB Source; one that touches tables of several sources is refused, not split,
  and it never goes through keep or analysis functions.
- **Why**: a split runs its pieces apart, so an approval of the whole would be applied piece by piece, with no
  transaction across them.

<!-- generated: spec-links — do not edit -->
- **Code**: `AgentWriteService#recognize`
- **Tests**: `WriteRunsOnTheSourceOfItsTablesTest`
<!-- /generated -->

## 6. Out of scope

- **Transport**: how a statement reaches the DB (direct, gateway, cloud API) is `proxy.md`'s. Post-processing is
  the same whatever the transport.
- **Schema lookup**: reading table and column metadata returns no data, so it is outside this pipeline.
- **Result post-processing**: turning returned rows back into readable values is `code_mapping.md`'s.
- **Prospector**: it runs no statement on a customer DB. A Gold SQL it leaves runs only when a person confirms it, as
  that person (SG-I15). So no SX-I9 row names it.
- **Survey**: its aggregate statements are an `ExecuteSql` of the operator tools (SUR-I8): as the person in the conversation
  (SX-I9 row 1). It has no execution account of its own, so no SX-I9 row names it.
- **Questions across sources**: `federation.md`'s. The system neither splits nor rewrites the agent's statement
  (FED-I13), except a Federation SQL statement it sends whole; each extraction statement the agent writes per source
  takes this spec's execution path as is.

## Appendix

### Open questions

- **SX-C2 row 5 — does a failed mark encryption refuse or fall back?** This spec refuses only permission and
  decide source failures, which leaves marking to fall back; PX-IENC3 rejects a position that cannot be wrapped.
  Today the code refuses on any marking failure.

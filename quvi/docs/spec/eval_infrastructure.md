# Eval Infrastructure — Business Intent (harness)

> ID prefix: TI
> Related: `sql_eval.md` (SE — result-set equivalence; it shares this file's rule-number space, so a new
>   number is the largest across both files + 1), `conversation.md` (session, turn, history reconstruction),
>   `nl2sql_runtime.md` (AskUserQuestion), ADR [`0040`](../adr/0040-supervisor-nl2sql-absorption.md).
> Sections 4, 5 and 13 are empty numbers.

## 1. Purpose / Why

The Eval **harness**: it runs registered Eval Cases and owns what is run, stored, classified and
routed, and when. **No axis that judges a result lives here**:

| Axis | Owner |
|---|---|
| Result-set equivalence (gold vs pred, alternative gold, gold transformation space) | `sql_eval.md` |
| Trajectory — which tool was called, with which arguments, in which order | this file, §12 |

The answer sentence is on no axis (TI-I86): Eval locks the **data recipe** quvi-data emits.

This file owns:
- execution, payload caps and Eval Profiles (§3);
- automatic classification of gold SQL on four axes (heterogeneous, homogeneous, feature coverage,
  multi-turn) for regression scoping and dedup; the first consumer is the admin filter (§7);
- case identity and numbering (§8), result persistence and the Version lifecycle (§9);
- multi-turn cases — their stored shape, the outcome-kind table, axis combination (TI-I34), turn-0 opt-in
  (TI-I43) (§10). Classifying a response is **deterministic** from the
  response alone and is **routing** to the axes that judge; judging belongs to `sql_eval.md` (result set)
  and §12 (Trajectory);
- case import and export (§11);
- Trajectory — the sequence of Expected Calls and its judging, order constraints, Prohibited Calls (§12).

## 2. Vocabulary

### States

| State | Meaning |
|---|---|
| RUNNING | A run in progress. |
| COMPLETED | A run that ended normally. The only state a comparison baseline is taken from (TI-I26). |
| CANCELLED | A run that was stopped (TI-I57). |
| ERROR | A run that ended in error. |
| pending | A result whose answer is claimed and whose judging has not ended; its overall verdict is NULL. Valid only until the run is finalized (TI-I60). |
| Pass / Grain / Range / Undecidable / Fail | The five verdicts of result comparison, defined in `sql_eval.md`. |
| notJudged | Run, but no verdict was left (cancelled, partial save failure, unconfirmed). |
| notRun | Run nowhere in the current Version or its version chain. |
| current / baseline | A shown result's origin: run on the Version queried / filled from the version chain (TI-I25). |
| NULL | A scoring setting with no value. It is a value: "follow the global setting", and in the global row "follow the product default" (TI-I61, TI-I62). |
| train / heldOut | The two sides of an Eval Case in an Eval (TI-I99): train cases are read in detail to find what to fix; heldOut cases are only counted, to see whether a fix generalises. |

### Actions

| Action | Meaning |
|---|---|
| run | Judge the SQL an agent answers each case with (pred) by executing it and its gold. |
| judge | Decide a turn's or a case's verdict from its axes (TI-I34). |
| classify | Assign an item to one class: an Eval Case to a group on an axis (§7), a turn's response to an outcome kind (§10.2), a case to flip (TI-I83). |
| compare | Pair two sets of results by case_key and classify each pair (TI-I82). |
| save | Write an Eval Case, Eval Profile, run or result row. |
| reject | Refuse a request, a row or an import; what is rejected is not saved. |
| overwrite | Rewrite an existing Eval Case through the edit path; its raw id, display_no and run history stay. |
| delete | Remove rows; in a cascade, children first. |
| read | Interpret an imported file into Eval Cases, in header mode or position mode. |
| resolve | Replace NULL with the value it follows, at the moment of use. |
| show | Put a value on a screen or in a tool response. |
| omit | Leave something out of a response, an export or a count. |
| fill | Show, for a case with no result in the Version queried, a result from the version chain (TI-I25). |
| compact | Renumber one Version's display_no densely 1..N, keeping the current order. |
| stop | Close a RUNNING run as CANCELLED (TI-I57). |
| finalize | Move a run to COMPLETED, CANCELLED or ERROR. |
| fail | Set a result's verdict to Fail. |
| record | Persist an observation with a result (a refusal, a context difference). |
| move | Re-attach a run or result to another Version. Copying counts as moving. |
| open | Create an agent-driven run and hand out its questions (TI-C20). |
| submit | Hand in the one SQL an outside agent answered a case with, for the server to judge and record (TI-C21). |

### Other terms

- **gold / alternative gold / pred / gold result / pred result / evaluate / condition_cols / Pass / Fail**:
  defined in `sql_eval.md` Vocabulary.
- **Outcome kind**: the table is in §10.2.
- **Data recipe**: what a turn leaves that can be read deterministically — the SQL it made and its
  result, the sequence of tool calls (Trajectory), and the kind it ended in. The answer sentence is not part of it.
- **Eval Profile**: a named set of Request Attributes that Eval loads instead of the runner's when it
  runs an Eval Case, and that the Access Rule preview shapes its sample with (AS-A4). It lives in the
  Universe; an Eval Case names it (TI-I85).
- **Run level**: the Effort Preset (`agent.md` PL-I15) a run answered every case on; a run records it in its own column, and a run without one has none.
- **Pass level**: the lowest Effort Preset on which an Eval Case must Pass; a run on that level or a higher one
  judges it (TI-I94). Empty is normal.
- **Agent-driven run**: an agent outside quvi-data answers each case and submits the SQL it would answer with;
  quvi-data only hands out questions, judges and records (§14). quvi-data answers no question itself, so it starts no
  other kind of run; a recorded run without the mode `agentDriven` in its conditions is history. Its run conditions
  carry the mode `agentDriven`.
- **Driver / answering agent**: in an agent-driven run, the client that opens the run and submits answers, and the agent
  — a sub-agent, a sub-session, or the driver itself after clearing its context — that answers one question at a time.
- **Noise**: how much a split's success rate moves across completed runs on one Version under the same conditions and
  cases (TI-I103).

## 3. Invariants (execution and payload)

#### TI-I85 · An Eval Case that names an Eval Profile is judged with that Profile's values
- **When**: an Eval Case runs. An agent-driven run looks up the Profile per Eval Case; a run request carries no
  values
- **If all**:
  - the Eval Case names an Eval Profile
- **Then**: run gold **and** the submitted SQL (pred) with the Profile's values instead of the runner's Request Attributes
- **Otherwise**: run gold **and** pred with the runner's Request Attributes
- **Also**:
  - *Values live only in the Profile; results, run conditions and exports keep names.* A Profile is one
    text-store row per (Universe, Profile name): name → one value or a list, an empty list meaning "no
    such value". The Eval Case holds only the name, in a column of its own row — a short value that is
    absent by default (DL-I20) — and no new table: removing the feature means no longer reading the Profile
    rows and that column. The run-condition snapshot keeps the list of Profile names
    used; each result keeps the name its Eval Case used. The sheet carries the name in a `evalProfile`
    column (header mode, TI-I36), never values. A Semantic Layer file's `evalCases` carry names only; a
    Eval Case whose name has no Profile in the importing Universe is rejected before running, like a misspelt name.
  - *Version*: the Eval Case's reference is an authored field of its Version and follows fork and merge.
    The Profile lives in the Universe, not in a Version: an edited value is used from main's next run.
    Dissolving the Universe deletes its Profiles.
  - *Values fill like Request Attributes*: names compare ignoring spelling form (AS-I3a), a list expands
    into `IN`, an empty list is `IN (NULL)` (AS-I3b). So **saving filters**: two names that fold to one, a
    name outside the placeholder token shape, and a value with a backslash or control character (it would
    stay unfilled at run time and fail closed) are not saved. A name is letters, digits and `_`, at most 30
    characters (the text-store field length and the Eval Case column's). There is no rename (delete and register again), so an Eval
    Case reference has no way to drift.
  - *A missing Profile rejects the run before it is created*, so no half-run stays in history. A
    registration request one of whose rows names an unregistered Profile saves **no row** (per-row filtering
    would silently drop only the misspelt rows). An edit that omits the field (null) keeps the reference and
    an empty value clears it, so one edit from a channel unaware of the field does not drop the Profile. A
    Profile named by an Eval Case in a live Version (main or a Branch) cannot be deleted; copies in past
    Versions never run again and do not block.
  - *Who*: registering, editing and deleting a Profile is System Admin's. Choosing one on an Eval Case is
    the same door as editing the Eval Case.
  - *It does not leak beyond the test path.* Human requests about data (the console conversation screen, SQL
    editor) have no place to carry a Profile. Two places read one: the Eval Case execution path, and the
    Access Rule preview, whose sample is shaped with the Profile chosen in it (AS-A4). So this is not storing
    Request Attributes (`access_shaping.md` §6): it is **test input** that changes nobody's permissions,
    and a stale value cannot skew production permissions.
  - *Trap*: for one comparison the thread's Request Attributes are set to the Profile and then **restored to
    the original** (not cleared). pred is shaped under the thread's attributes, which is how the
    Profile reaches pred. Clearing would make the next Eval Case on the same thread lose the runner's
    attributes; writing the values into run-wide options would grade a concurrently running neighbour with
    another Profile — so each Eval Case carries its own copy of the options.
- **Why**: with row permissions, the account that has data differs per Eval Case. Run with one person's
  values, Eval Cases that person cannot see get 0-row gold, so accuracy cannot be measured whether pred is
  right or wrong; an operator account with no IdP attributes has nothing to fill placeholders, and a direct
  connection rejects gold first. One value set sent per run is not enough: accounts differ per Eval Case. On permissions: a Profile's values claim
  another department, so whoever can write them can read gold and pred rows through anyone's view in that
  Universe. A Universe Admin cannot edit Access Rules (`auth_and_roles.md`), so opening this door would be a
  new way to widen view — the same line as "whoever can set a Request Attribute owns that authority".
  Choosing a Profile System Admin made for testing that Universe accepts that delegation.
  Without a Profile, gold takes the runner's values too: a comparison needs both sides under the same shaping
  (`sql_eval.md`), and gold shaped with none fails closed on a placeholder rule and is always refused by a
  `deny` rule while pred is not. Gold then depends on the runner — that is what the runner can see; an Eval
  Case whose answer must not depend on who runs it names a Profile.

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalComparisonJudge#goldRequest` · `EvalProfileService` · `RequestAttributeContext#supplyWith`
- **Tests**: `EvalCaseEvalProfileReferenceTest` · `EvalProfileValuesTest` · `EvalProfilesSettingAreaTest`
<!-- /generated -->

#### TI-I6 · A result preview is the first 5 and the last 5 rows
- **Applies to**: the result preview in a response payload
- **If all**:
  - the result has more than 10 rows
- **Then**: show the first 5 and the last 5 rows with the total row count (the omitted middle is implied by the count)
- **Otherwise**: show all rows
- **Why**: comparison uses the full result; only the shown rows are cut, to save payload and keep display
  consistent. The top alone misses the tail of sorted or aggregated results (the last group, a total row).
  Completeness travels in the verdict, so the preview is a diagnostic sample.

<!-- generated: spec-links — do not edit -->
- **Code**: `ResultPreview#of` · `RetainedRows#retain`
- **Tests**: `EvalResultPreviewTest` · `EvalResultRowsCappedTest`
<!-- /generated -->

#### TI-I6b · Result rows load at three depths, each capped
- **Applies to**: every response that carries result rows. No depth carries an unbounded result array
- **Evaluation**: first matching row, top to bottom

| # | Condition | show |
|---|---|---|
| 1 | page entry (the page-entry results query) | NONE: no rows, and the text store is not read; a table loads on demand |
| 2 | a list, a run detail, or `ReadEval` view `status` | PREVIEW (TI-I6) only; the full table is a single-result detail on demand |
| 3 | otherwise | FULL (one result's detail): the full gold and pred rows up to `app.eval.detail-max-rows` (default 200); beyond it the first N rows, the preview's total count telling there are more |

- **Also**:
  - The transmit cap and the number of rows a client shows are separate devices whose defaults are the
    same number. The client trims received rows to its own cap, so what it shows stays constant whatever is sent.
    Both rest on "rows are a diagnostic sample", so raising one alone wastes (transmit > display) or does
    nothing (display > transmit) — **raise them together**.
  - Persisted rows stop at the FULL cap too: a result record keeps gold and pred rows up to the cap plus the
    total count, and no depth reads further. The full set grading uses exists only at grading time: when pred
    exceeds the result store's retention window (NR-I17), that statement is re-read for comparison — the
    same moment as executing gold there and then.
- **Why**: rows are a sample, so loss is allowed. A run-detail page's payload multiplies (results × rows per
  result) past the proxy's response buffer, so lists carry previews only; an uncapped FULL would let one large
  case overflow it alone. Comparison and evaluation are full regardless (SE-I5). Persisting the full set would
  pile up per case per run with no surface that reads it (ADR [0175](../adr/0175-nl2sql-result-store-keeps-first-page-and-rereads-the-rest.md)).

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalExecutionController#getLatestResults` · `EvalRunService#buildResultDtos` · `EvalRunService#getLatestResultsPerTestWithBaseline`
- **Tests**: `EvalResultPreviewTest` · `EvalResultRowsCappedTest`
<!-- /generated -->

#### TI-I8 · One defaults constant is the single source of Settings defaults
- **Applies to**: Settings field defaults (the use-site spec of each field settles its value)
- **Rule**: one defaults constant. quvi-data and web_quvi's admin part both use it as the use-site fallback. No
  default is put in a DB column default or an entity default.
- **Why**: a second source drifts out of sync.

<!-- generated: spec-links — do not edit -->
- **Code**: `SettingService#productDefaults`
- **Tests**: none
<!-- /generated -->

#### TI-I57 · One stop key, the run's id
- **When**: a RUNNING run is stopped
- **Then**: finalize the run as CANCELLED, not COMPLETED, keeping the results already judged; it takes no more
  answers
- **Otherwise**: (the run is no longer RUNNING) nothing changes
- **Also**: the run's id is the only key: the stop by run id — the Eval screen's run history and `EditEval` op `stop`
  from the agent or MCP, one core path — stops a run without knowing who opened it. The agent that is answering is not told;
  its next answer is refused because the run is closed.
- **Why**: a run is a record in the DB and the agent answering it runs outside quvi-data, so closing the record is the
  one thing a stop can do and the one every client can reach.

<!-- generated: spec-links — do not edit -->
- **Code**: `EditEvalHandler` · `EvalExecutionController#stopRunById` · `EvalRunService#markCancelledIfRunning`
- **Tests**: `StoppingARunClosesItAndRefusesItsNextAnswerTest`
<!-- /generated -->

#### TI-I56 · Gold runs on one source, the one Semantic Layer resolve picks
- **Applies to**: where a turn's gold executes
- **Evaluation**: first matching row, top to bottom

| # | Condition | run |
|---|---|---|
| 1 | the semantic tables the gold touches span two or more sources | only as TI-I87 splits it; a gold that does not split is not run |
| 2 | the gold touches a semantic table | yes, on that semantic table's source, as pred's Semantic Layer resolve would send it |
| 3 | otherwise | the gold touches no semantic table: yes, at the turn's Gold Source; empty on a follow-up turn: turn-0's; empty on turn-0: the Universe's only DB Source. A Universe holding several DB Sources: no, refuse — no default source is picked (SX-I11) |

- **Also**: the Gold Source is a **starting point**: a gold that touches a semantic table goes where Semantic Layer
  resolve sends it (rows 1–2), so a Universe holding several sources does not stop it. The one gold such a Universe stops
  is one that touches no semantic table and has no Gold Source on its turn or on turn-0. A turn's alternative golds share
  its coordinate. An edit or a file import's overwrite (TI-I59) that omits a turn's Gold Source keeps the stored one —
  on a follow-up turn only while the turn at the same position asks the same question; one that names it replaces it.
- **Why**: several sources may share a Universe because Semantic Layer resolve decides where to run. A different
  rule for gold would make pred and gold of one question come from different DBs. A gold that touches no semantic table
  gives resolve nothing to decide with, so no source can be decided, and taking the first source would be a guess that can
  silently read other data (SX-C2); the person who writes the gold names the source. Alternative golds share the coordinate
  because they are other answers to the same question; a different source makes it a different question (ADR
  [rk4p7z](../adr/rk4p7z-gold-runs-where-sl-resolve-sends-it.md), ADR
  [tqdjra](../adr/tqdjra-a-gold-that-reads-no-semantic-table-and-names-no-source-is-refused-on-several-sources.md)). An edit
  that drops a Gold Source it did not carry silently moves that turn's gold to turn-0's source; the edit screen has
  no input for a follow-up turn's.

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalComparisonJudge#goldRequest` · `EvalComparisonJudge#resolveDbConnection` · `SemanticSqlGateway`
- **Tests**: `GoldSourceCoordinatePersistenceTest`
<!-- /generated -->

#### TI-I87 · A gold written as Federation SQL is split at the scopes that read semantic tables; each piece runs on its own source
- **Applies to**: a gold statement whose semantic tables sit on two or more sources
- **Rule**:
  - the gold stays one SQL statement, a Federation SQL. A **piece** is the outermost scope that reads semantic tables of one
    source and no CTE: a top-level CTE body or a parenthesized subquery (`FROM (SELECT …) x`, `JOIN (SELECT …) x`, `IN (SELECT …)`).
    The two forms are the same thing. A scope that reads semantic tables of two or more sources is not a piece; the
    subqueries inside it are. A piece runs on its source, in that source's dialect, exactly as written. Everything
    else is the **assembly**; it reads the pieces by name and runs in the substrate dialect (FED-I3 — nothing is
    translated). The source of a piece is derived from the semantic tables it reads, as Semantic Layer resolve does for
    any statement; no source is named.
  - a CTE piece keeps its CTE name. A subquery piece is replaced in the assembly by a generated name that collides
    with nothing in the statement: `FROM (SELECT …) x` reads `FROM <name> x`; in any other position (`IN`, scalar)
    it reads `(SELECT * FROM <name>)`.
  - a piece passes the gate a single-source gold passes (Semantic Layer resolve, Access Rule shaping) and is loaded as a
    federation slice. The assembled result gets Code Mapping reverse mapping through the load lineage, as an agent's
    assembly does, and the loads end with the gold.
  - refused, with a reason that names the piece: the assembly reads a semantic table directly · a scope that spans
    sources reads a semantic table directly instead of through subqueries · a CTE or subquery reads a semantic table and
    another CTE · a piece reads semantic tables of two sources and has no subquery to descend into · a piece is named
    like a semantic table · `WITH RECURSIVE` · a column list on a piece · a piece over the slice budget (a truncated
    table never becomes an answer).
  - a gold whose semantic tables sit on one source is not split; it runs as it always did. The exception is a gold whose
    assembly calls a distribution function the system provides on the substrate (AF-I1): no source has it, so the
    gold is split the same way.
  - the split and its source decision are shared with the collection query (SX-I11) and with saved Federation SQL
    (report datasets and Data Endpoints, FED-I13.1), not owned by grading.
- **Also**: the statement cannot be parsed in one dialect, so the split reads quotes, comments and parentheses only and
  matches semantic table names as tokens. A column named like a semantic table inside a piece counts as reading that
  semantic table; quoting beyond standard SQL, PostgreSQL `E'…'` and dollar quotes and Oracle `q'[…]'` is not read. A
  subquery that refers to a column of the statement around it cannot leave it and fails on its source. A split gold's
  masking display plan is all-or-nothing: the assembled table is not traced back to piece columns, so every column is
  masked for a viewer when any piece touched a column masked for that viewer, and none otherwise; whether it touched a
  sensitive column is still decided per piece.
- **Why**: grading looks at the final result data, not at how it was fetched. A notation of its own would be an
  intermediate representation the agent cannot write reliably; plain CTEs and subqueries are SQL it already writes,
  and a piece's source is already a function of its semantic tables.

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalComparisonJudge#executeGold` · `FederationSqlRunner` · `StatementSplitter`
- **Tests**: `FederationSqlRunnerTest` · `StatementSourcePlannerTest` · `StatementSplitterTest`
<!-- /generated -->

#### TI-I88 · A turn whose answer depends on what the data shows has a gold computed from the data by conditional SQL
- **Applies to**: the gold of a turn whose answer depends on what the data shows: a value the next query needs (a
  launch date, a campaign start), or which axis to cut by, which value to narrow to and when to stop
- **Rule**:
  - pred is the result of the SQL the agent submitted. An answer that reached the same place by
    another order passes, because only that table is compared.
  - the gold is plain SQL (subqueries, CTEs, `CASE`, window functions, `WHERE`/`HAVING`, `UNION ALL`) that returns, on
    the data it runs against, the table the answer should show: for a drill-down, the first breakdown when no value
    explains most of the variation, otherwise the breakdown the descent ends on.
  - every criterion the answer depends on (baseline period, measure, axes and their order, the threshold for "explains
    most of the variation", the smallest change worth judging, depth) is written in the gold, in a leading CTE; the
    harness sets none. A measure with undeclared additivity, or a table roll-up cannot hold, is Undecidable as for any
    other gold (SE-I75).
  - gold and pred run at the same moment on the same data (SE-I1), so the gold does not go stale as data moves.
- **Why**: the comparison already tolerates the shapes such a turn leaves; what a stored gold cannot do is pick its
  table by the data. Conditional SQL does, with no new gold type and no new setting. The criteria the gold fixes are
  the Semantic Layer's definitions, which the case author makes explicit; a default and a cap in the harness would be
  definitions no case has asked for.

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalComparisonJudge#executeGold`
- **Tests**: none
<!-- /generated -->

#### TI-I91 · A turn whose gold does not run ends before pred
- **Applies to**: a turn that expects SQL and has a gold — a single-turn case, or any such turn of a multi-turn case
- **Evaluation**: first matching row, top to bottom

| # | Condition | run | judge |
|---|---|---|---|
| 1 | gold runs | pred runs | by the axes (TI-I34) |
| 2 | otherwise | pred does not run | Fail, with gold's error as the reason |

- **Also**: gold runs first; pred runs after it. "does not run" is a gold rejected before execution (shaping, source routing) or failing in execution. A
  turn with empty gold is an authoring error, not this rule (TI-I31).
- **Why**: a gold that does not run cannot be graded, so spending time on pred buys nothing for the verdict.

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalComparisonJudge#executeGold`
- **Tests**: none
<!-- /generated -->

#### TI-I59 · Gold registration rejects a duplicate question in the Version
- **When**: a gold SQL case is registered, on every path (an applied Suggestion and manual registration, `suggestion.md`)
- **Evaluation**: first matching row, top to bottom

| # | Condition | save | overwrite |
|---|---|---|---|
| 1 | the Version written to (a Branch, TI-I14) has no case with the same (Universe, Version, question) | yes | — |
| 2 | an operator's file import chose overwrite **and** exactly one such case exists | no | yes: the row becomes that case; fields absent from the file become empty, except what the file cannot carry, which stays: a Gold Source as TI-I56 says, and whether the case is left in the Starter Question draw (SQ-I18); one case per question still |
| 3 | otherwise | no: reject (with several such cases left from before this rule, none is chosen); the operator edits the existing case | no |

- **Also**:
  - The check runs at write time, within that Version only. Merge does not re-check: two Branches adding the same
    question separately put two such cases on main once both merge, with different case_keys (§8.2), so diff sees
    two items. A known gap (ADR [c4tq8w](../adr/c4tq8w-test-cases-ride-the-semantic-layer-version-axis.md)).
  - Reject is the default. Review approval never carries the overwrite choice: it would overwrite human-written gold
    with automatic registration.
  - No per-dialect relaxation. A Universe mixing dialects would give one question per-dialect answers, but ADR
    [0087](../adr/0087-tenancy-model-universe-over-sources.md) D10 forbids a source joining later (a changed source
    set is a different Universe, a fork), so that never happens (TI-I17).
- **Why**: the same question is asked again often, but duplicate gold blurs the answer distribution; one question,
  one answer keeps the test distribution coherent. Overwrite exists because fixing gold by downloading, editing and
  re-uploading was blocked: deleting and uploading shifts numbers and cuts history. A setting the file cannot carry
  stays because emptying it is not the file's choice: a case the operator took out of the Starter Question draw would
  silently come back to the chat's first screen; that setting is written only on the case's edit screen.

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalCaseSheetFormat` · `EvalCrudService#addEvalCases` · `EvalCrudService#updateEvalCase`
- **Tests**: `EvalCaseFileEndpointsTest` · `EvalCrudServiceDuplicateRejectionTest`
<!-- /generated -->

#### TI-I61 · An unset scoring setting is stored as NULL, and no save path turns it into a default
- **Applies to**: a case's nine scoring settings — six result-comparison (`tolerance`, `ignoreRowOrder`,
  `ignoreColumnOrder`, `allowExtraColumn`, `allowWiderRange`, `codeLabelEquivalent`) and three performance thresholds
- **Rule**:
  - each has **two states, not three**: a set value, or NULL. NULL is not "not entered" but the value "**follow
    the global setting**" (edited in Eval's Global settings, ADR 2ojq4f), resolved at run time.
  - global settings are a Semantic Layer Version's values (SV-I1): a run resolves them from the Version it runs on,
    a list or authoring view from its list's Version. Like Eval Cases, they are edited on a Branch; on main the save forks one (SV-C16).
  - no authoring path (web UI, Excel import, agent) promotes NULL to a concrete value.
  - in return, **everywhere a case's settings are shown, an inherited item is stated as inherited, with the global value
    it resolves to** — never as a blank.
  - a **reset of existing cases** goes with this: a person runs it (not an automatic migration), and before running
    it states the target count and that "values set on purpose are cleared too". The agent may propose the same reset
    for one case, field by field; it is an Eval Case change a person applies (SG-A10).
- **Why**: without this the global setting applies to no case. The add/update paths once filled NULL with
  defaults (true/true/true/0.01), to close the gap between a display drawing NULL booleans as ON and the value
  applied; afterwards no blank case existed, and the global fallback of four result-comparison items became dead
  code. The three thresholds kept storing NULL and their fallback stayed alive; that asymmetry is the evidence.
  Display and effect meet on what is **shown**, not the save path, which would erase a whole state (inheritance).
  Cases created while that fill was live hold values no operator chose, and the system cannot tell an automatic fill
  from an intended setting, so the reset is a human action.

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalComparisonJudge#buildEvalOptions` · `EvalCrudService#addEvalCases` · `EvalCrudService#resetEvalSettings` · `GlobalEvalSettingsService#buildGlobalEvalSettings`
- **Tests**: `ASuggestedEditPutsScoringBackToTheGlobalSettingTest` · `EvalComparisonServiceEvalOptionsFallbackTest` · `EvalCrudServiceEvalSettingsInheritanceTest` · `GlobalEvalSettingsServiceTest` · `SlExportImportLegacyTest`
<!-- /generated -->

#### TI-I62 · A NULL boolean in the global settings row also follows; it is shown as its resolved value
- **Applies to**: the booleans of the global settings row and where they are edited (Eval's Global settings)
- **Evaluation**: first matching row, top to bottom

| # | Condition | show |
|---|---|---|
| 1 | the field is `allowWiderRange` | one of three states (not set, on, off); not set is shown in words: `Not set — Range (needs review)` |
| 2 | the field is unset **and** the server sent no default for it | no value, and not editable |
| 3 | otherwise | the resolved value, on or off: the stored value, else the product default the server sent |

- **Also**:
  - as TI-I61's case NULL follows the global value, the global row's NULL is the value "**follow the product
    default**", not off. Resolved values: the four result-comparison items take the evaluation option defaults
    (`true`/`true`/`true`/0.01), `codeLabelEquivalent` the product default off, the other booleans the
    product-default constant.
  - a field the person did not touch, or touched and returned to the resolved value, is not put in the save. The
    person has no way back to NULL (except row 1).
  - resolved values come **from the server**, never written into the client: two copies would let the client keep
    an old default after the product default changes. TI-I61's "전역 따름 (0.01)" is server-resolved too, not a copy.
- **Why**: the operator asks one thing, "is it on now?", and the parent values are product constants, not operator
  choices, so choosing between "follow the default" and the same value stated explicitly gains nothing; hence no
  three-state control. What must hold is that NULL never **reads** as off: drawn alike, NULL and `false` cannot be
  read, and what cannot be read cannot be kept from being written wrong. One deployment had `ignoreRowOrder`,
  `ignoreColumnOrder` and `allowExtraColumn` flipped to explicit `false` — all three resolve to `true`, so grading
  silently tightened — while the screen drew NULL as off too, so the operator could see it nowhere. `allowWiderRange` has no product default: its NULL means "leave it as
  Range (for a person to see)" (SE-I81), and returning to NULL is a judgment the operator may make.

<!-- generated: spec-links — do not edit -->
- **Code**: `SettingService#productDefaults`
- **Tests**: `GlobalEvalSettingsServiceTest` · `SettingProductDefaultsTest`
<!-- /generated -->

## 6. Out of scope

- **Result-set equivalence** — `sql_eval.md` (SE-I1–SE-I5, SE-I35, SE-I44, SE-I45, the `evaluate` contract,
  excluding large-result comparison, excluding IR-unit evaluation).
- **Judging the answer sentence's content** — not out of scope but a **non-goal** (TI-I86). No keyword gate and no LLM
  judge, and the verdict a person leaves on a turn's answer is not counted as a signal either: it is a signal the
  result screen gets by asking people (ADR 0126). The quality of putting an answer into sentences is the evaluation
  target of the orchestrator that writes it.
- **Questions whose right answer is zero rows** — Eval does not lock them. 0-row gold does not count as passing
  (SE-I2), and saying a 0-row result as "nothing found" is the orchestrator's. Answers that end in words without SQL likewise.
- **A cache policy different from the production execution path** — tests use production's SQL execution path; cache policy is delegated to PL-I9 and `code_mapping.md`'s invalidation by data-change events. No separate
  cache policy here.
- **Automatic failure diagnosis** — none. This file stops at running, classifying and persisting.
- **Settings default values** — TI-I8 fixes where a default lives, not what it is; the default of each quvi-data setting
  field belongs to the use-site spec of that field.

## 7. Classification

> A sub-domain that classifies registered gold SQL automatically for regression scoping and dedup. Classifying changes
> no data, and it *consumes* the references extraction module of `semantic_layer.md` §4 as its first feature source.

### 7.1 Purpose / Why

- Eval gold SQL accumulates to hundreds or thousands of cases in an enterprise. The standard practice is that QA
  does not run all of it on every regression but splits it by some criterion; automating that criterion is §7's job.
- On top of the two splits operators made by hand — **heterogeneous** (isolate tests using unrelated tables, so a
  partial Semantic Layer edit narrows the regression scope) and **homogeneous** (run one of semantically near-identical
  queries, dedup) — the commonly used axis **feature coverage** is enumerated too.
- The first consumer is the Eval filter, directly tied to QA deciding "which group to run".

### 7.2 Vocabulary (classification)

- **Classification axis**: one of four enumerated — heterogeneous, homogeneous, feature coverage, multi-turn.
- **Heterogeneous group**: tests using the same semantic table set. Its group key is the semantic table set.
- **Homogeneous cluster**: near-duplicate tests with the same canonical SQL hash. Cluster key = that hash. It reads
  the gold SQL text, not references, so it calls no SQL analysis (TI-A30).
- **Feature coverage**: classification by which Semantic Layer features (Expression, Join, condition_cols, …) a test
  uses. The concrete feature set is implementation.
- **Multi-turn axis**: classification by a case's number of follow-up turns; group key = that number (0 = single
  turn). See §10. It reads follow-up turn meta, not gold SQL references, so it calls no SQL analysis (TI-A4).
- **References**: the (tables, columns) metadata extracted from gold SQL, meaning the same as in `semantic_layer.md` §4.
- **Unclassified group**: the group holding tests that could not be classified because extraction failed.

### 7.3 Invariants (classification)

#### TI-I9 · Five classification axes, enumerated
- **Applies to**: the set of classification axes
- **Rule**: {heterogeneous, homogeneous, feature coverage, multi-turn, Pass level}. An axis is added or removed only by
  a spec PR. The multi-turn and Pass level axes use case meta, not references (TI-A4); the homogeneous axis uses the
  gold SQL text (TI-A30).
- **Why**: defining only a framework weakens the contract, and ad hoc axes added in operation shake what a
  classification means. Classification drives QA's regression decisions directly, so an ambiguous axis breaks trust.

<!-- generated: spec-links — do not edit -->
- **Code**: `ClassifyAxis` · `EvalCaseClassificationService#classify`
- **Tests**: none
<!-- /generated -->

#### TI-I10 · References are the single first feature source
- **Applies to**: every classification axis (the multi-turn axis, TI-A4, and the homogeneous axis, TI-A30, are the
  intended exceptions)
- **Rule**: only the references the SQL analyzer returns, or AST features derived from them. NL embeddings,
  operational signals, external metadata or any other source violate this.
- **Why**: cascade, validation and classification share one references module (`semantic_layer.md` §4), so the
  operating mental model is one. Another source would give a Semantic Layer change several paths into classification.

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalCaseClassificationService#analyzeAllParallel` · `EvalCaseClassificationService#classify` · `SqlReferences`
- **Tests**: none
<!-- /generated -->

#### TI-I11 · The heterogeneous group key is the semantic table set
- **Applies to**: the heterogeneous axis
- **Rule**: two tests with the same semantic table set are in the same group; otherwise in different groups. When an
  operator edits semantic table X's Semantic Layer, only groups whose set contains X are regression targets, and groups
  without X are guaranteed unaffected.
- **Why**: semantic table set keys keep a hub table (a ledger, a customer master that nearly every test references) from
  making a mega group: `{hub, A}`, `{hub, B}` and `{hub, A, B}` are different groups, so scoping a partial edit stays
  simple. A "references are disjoint" definition would put everything into one group through the hub, meaningless in operation.

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalCaseClassificationService#classifyHeterogeneous` · `SqlReferences#extract`
- **Tests**: `EvalCaseClassificationServiceTest`
<!-- /generated -->

#### TI-I12 · The homogeneous cluster key is the canonical SQL hash
- **Applies to**: the homogeneous axis
- **Rule**: two tests with the same canonical SQL hash are in the same cluster. Canonical means a deterministic
  transform that hashes the same SQL differing only in literals alike and uses no vague criterion such as semantic
  similarity (the algorithm is implementation).
- **Why**: "the same query with only the WHERE literal different" is caught exactly. Semantic similarity would risk
  silently merging two separate tests an operator registered on purpose.

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalCaseClassificationService#canonicalize` · `EvalCaseClassificationService#classifyHomogeneous`
- **Tests**: `EvalCaseClassificationServiceTest` · `HomogeneousCanonicalFormTest`
<!-- /generated -->

#### TI-I13 · References are computed on demand
- **Applies to**: per-test Semantic Layer references
- **Rule**: computed by the SQL analyzer at call time. No persistent cache; an in-memory cache removes repeat calls
  only within one call unit (one classification batch).
- **Why**: the same policy as `semantic_layer.md` §7 cascade, so references extraction stays one invariant.
  Classification always matches the Semantic Layer at call time, so QA never narrows regression groups wrongly on a
  stale classification.

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalCaseClassificationService#analyzeAllParallel` · `EvalCaseSqlAnalyzer#createShared`
- **Tests**: none
<!-- /generated -->

#### TI-I14 · Eval's Version is the shared active Branch
- **Applies to**: the Version that Eval's screen, runs, classification and Eval Case writes act on
- **Rule**:
  - classification computes references at the call's versionId. Eval Cases and references are version-bound — each
    Version has its own Eval Case copies (SV-I1) — so the versionId decides what is classified and what the result is.
  - that versionId comes from the **shared active Semantic Layer Branch context**, the same Branch context
    the agent uses. Eval has no version selector of its own; it binds to the active Branch. A run's Eval Case opened
    on that run's Version is a read-only look back, not a selection (TI-C11).
  - **Eval's Branch is always the agent's.** If the two point at different Branches, "what is seen" and
    "what runs" diverge; the moment Eval picks a Branch on its own, results and classification speak of different
    baselines.
  - *Resolution*: the Version Eval shows follows **only** the server's active-branch query (the
    current user's active Branch), and that query reads **only the operator channel pointer** (SV-A12:
    every path that decides the agent's Branch sets this pointer). Absent, expired or stale → main. No second source such
    as session persistence is read; that is how this is guaranteed. A failed query is shown as an error, not covered
    with main. Eval asks again on entry and whenever the person comes back to it.
  - *Intended result*: the admin's own Branch choice is a Branch pick too. Choosing a Branch there sets the same
    operator channel pointer the agent's Branch pick sets (choosing main points it at main, SV-A12), so Eval
    follows it; the Semantic Layer editor has no selection of its own and opens on that Branch. A choice made in any
    of them moves all of them.
  - **the active Branch is also where Eval Case writes go.** Eval Case writes — add, edit, comparison settings,
    scoring-settings reset (TI-I61), delete, file import (overwrite included, TI-I59), Gold
    Digger approval — pass the same gate as other Semantic Layer edits: written only to a Branch, rejected on the
    active main and on a Branch with an open PR (SV-I10), and requiring Semantic Layer Editor (`auth_and_roles.md`). A
    write naming a case by raw id goes to that row's Version; add takes versionId explicitly, and an empty one resolves
    to the caller's active main and is therefore rejected (no silent default, SV-I2). When Eval points at main it
    says so and still lets the person write: quvi-data rejects the write and the save forks a Branch (SV-C16). Writing is
    closed to the person only on a Branch frozen by an open PR, or for a user without Semantic Layer Editor; the
    server does the rejecting.
- **Why**: a Version is chosen once per active Branch (the agent's or the admin's Branch pick, a Branch the agent
  opens), and Eval, run and classification all follow that one Branch; admins never need a different Version in
  Eval, so a selector of its own is redundant —
  the Version is shared through the active Branch, like display_no scope. There is no silent default: the active Branch
  is itself set explicitly. Two sources differ in expiry and refresh timing and would end with two screens saying
  different things. The server answers main even for "no session", so a client fallback to main only creates a false
  display. Eval asks again when the person comes back because it has no push channel and must follow a Branch
  picked in another tab. Writes go to the Branch so a Semantic Layer change and the gold fix it needs ride one PR — the
  approver sees both, and the PR gives the Eval Cases' change history and approval record; if the Branch followed and
  the Branch written diverge, "what is seen" and "what was fixed" diverge (ADR [c4tq8w](../adr/c4tq8w-test-cases-ride-the-semantic-layer-version-axis.md)).

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalCaseVersionService#requireWritableVersion` · `SlVersionController#getActiveBranch`
- **Tests**: `BranchContextServiceTest` · `EvalCasesRideTheVersionAxisTest`
<!-- /generated -->

#### TI-I15 · Best effort, with an unclassified group
- **When**: references extraction fails for a test
- **Then**: classify that test into the unclassified group and classify the other tests normally
- **Otherwise**: classify it on the axis
- **Why**: consistent with cascade's try-catch skip policy. One test's failed analysis blocking the whole classification
  would hurt operations, and the unclassified group itself tells the operator which tests failed analysis.

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalCaseClassificationService#classifyOne` · `EvalCaseClassifyResponse`
- **Tests**: `EvalCaseClassificationServiceTest`
<!-- /generated -->

### 7.4 Contracts (classification)

#### TI-C1 · classify(universeId, versionId, axis) returns a group mapping
- **Applies to**: the classification call
- **Rule**: input universeId, versionId (the Eval Case copies to classify and the references baseline, TI-I14) and
  axis (one of TI-I9). Output: test → group key. Key formats differ per axis: heterogeneous, the serialized semantic
  table set; homogeneous, the canonical SQL hash; coverage, the enumerated feature-tag set. Tests whose extraction failed
  get the unclassified key. No side effects: it changes no persisted state and makes no external noise beyond the
  one-call in-memory cache.
- **Why**: classification must match the Semantic Layer at call time (TI-I13), and it only narrows what QA looks at.

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalCaseClassificationService#classify` · `EvalCaseClassifyResponse` · `EvalExecutionController#classifyEvalCases`
- **Tests**: `EvalCaseClassificationServiceTest`
<!-- /generated -->

#### TI-C2 · The Eval list filter gains an axis and groups
- **Applies to**: the Eval list query's filter
- **Rule**: the existing filter (search text, search target, case numbers, status) gains an axis and group keys.
  **One axis, several groups**; the selected groups are **unioned (OR)**, and the union is ANDed with the existing
  filter. No axis, or zero groups selected, applies no classification (unchanged behavior). The group filter only
  narrows what is visible and passes nothing to the agent or lower tools through a separate channel: selected groups
  expand into case ids, which go through the existing selected-ids channel as they are.
- **Why**: the union lets groups tied by a join table regress together, or several small groups run as one unit.

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalCaseSearchService`
- **Tests**: none
<!-- /generated -->

### 7.5 Intended asymmetries (classification)

#### TI-A1 · Per-test references are on demand while autocomplete has a 60 s cache
- **Applies to**: freshness of the two Eval features, autocomplete and classification
- **Rule**: autocomplete uses *catalog data* (lists of semantic tables, semantic columns, Expressions) with a
  60 s TTL cache; classification uses *per-SQL references* computed at call time. No unified cache policy.
- **Why**: catalog data changes rarely and tolerates 60 s delay; references must match the Semantic Layer at call time
  for regression scoping to be trusted. The data primitive and cadence differ.

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalCaseClassificationService`
- **Tests**: none
<!-- /generated -->

#### TI-A2 · Classification uses a different baseline from merge impact
- **Applies to**: the versionId context under which references are computed
- **Rule**: `semantic_layer.md` §7's merge-time impact uses the current main (where identifiers to be deleted still
  live); classification uses the shared active Branch (TI-I14). The same references primitive runs in different contexts.
- **Why**: impact has one merge entry point, so its baseline is deterministic; classification shows the regression
  scope of the active Branch QA is working on.

<!-- generated: spec-links — do not edit -->
- **Code**: `SlMergeEvalCaseCascadeService#computeImpact` · `SlMergeService#checkConflicts` · `SlMergeService#previewEvalCaseCascade`
- **Tests**: none
<!-- /generated -->

#### TI-A3 · The homogeneous key uses SQL structure only, not NL
- **Applies to**: the homogeneous axis
- **Rule**: the NL question could catch differences in meaning, but the key is narrowed to SQL only. An NL aid is an
  Open question, decided together with the canonical SQL signature primitive after seeing operational data.
- **Why**: determinism and reproducibility.

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalCaseClassificationService#canonicalize` · `EvalCaseClassificationService#classifyHomogeneous`
- **Tests**: `EvalCaseClassificationServiceTest`
<!-- /generated -->

#### TI-A4 · The multi-turn and Pass level axes are the intended exceptions to TI-I10
- **Applies to**: the multi-turn axis and the Pass level axis
- **Rule**: whether a case is multi-turn, and its Pass level, are decided by *case meta* (whether it has follow-up
  turns; the level it sets, TI-I94), not by gold SQL's structure, so they classify at once with no SQL analysis. The
  Pass level axis lists its groups in level order, then cases with none.
- **Why**: its freshness and cost model differ from the other axes, so they are not unified.

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalCaseClassificationService#classify` · `EvalCaseClassificationService#classifyMultiTurn` · `EvalCaseClassificationService#countFollowUpTurns`
- **Tests**: `EvalCaseClassificationServiceTest`
<!-- /generated -->

#### TI-A30 · The homogeneous axis is the second intended exception to TI-I10
- **Applies to**: the homogeneous axis
- **Rule**: the cluster key is a deterministic transform of the gold SQL text itself (TI-I12), not of the references
  the SQL analyzer returns, so the axis classifies with no SQL analysis.
- **Why**: the key depends on nothing but the gold SQL, so no Semantic Layer change can move it — TI-I10's reason, one
  path from a Semantic Layer change into classification, has nothing to guard here — and skipping the analysis spares
  the per-test analysis cost, as TI-A4 does. Deriving the key from the analyzer's AST instead belongs to the canonical
  SQL signature primitive in Open questions.

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalCaseClassificationService#analyzeAllParallel` · `EvalCaseClassificationService#classifyHomogeneous` · `EvalCaseClassificationService#classifyOne`
- **Tests**: `EvalCaseClassificationServiceTest`
<!-- /generated -->

### 7.6 Out of scope (classification)

- **Separate handling of hub semantic tables**: TI-I11's semantic table set key dissolves the mega-group problem. No UI
  or API to mark hubs.
- **Similarity classification by NL embedding**: a candidate for refining homogeneity; an Open question, grouped with
  the canonical SQL signature primitive.
- **Classification consumed by automatic flows such as the agent or CI**: the first consumer is the admin UI filter only.
  The agent using homogeneous dedup as an option is an Open question (lost learning signal vs saved LLM context and cost).
- **Visualizing classification results or graph layout**: UI detail, not this spec's.
- **Measuring classification accuracy** (automatic vs QA's manual classification as ground truth): a meta evaluation.
  §7 stops at defining the classification contract.
- **An external export format for classification results**: a separate decision, settled in another spec when needed,
  in the same vein as other domains' export contracts such as `code_mapping.md`'s.

## 8. Identity & Numbering

> The domain that lets people, agents and screens point at a registered test with one coordinate. The raw PK stays
> storage identity only; the number exposed is a separate presentation alias.

### 8.1 Purpose / Why

An Eval Case receives three reference needs at once: (a) person-to-person reference ("case 15 errors"), (b) the
argument of an agent's tool call (`ReadEval`, `StartEvalRun`), (c) one identifier shared by the Eval screen and
the agent. The raw PK is
immutable within its Version but large (5233, say) and gappy after deletes, rough for people and agents; a positional
index in a run list is small but changes with every filter and page, so it is no coordinate. Each meets only one need,
so there is a separate **single number, small (from 1) and always dense on screen (no gaps)**. display_no is re-packed
1..N on delete (TI-C5), so a person-to-person reference holds "within a stretch without deletes"; a stable reference
within a Version is the raw id's job, and an identity across Versions is case_key's (TI-I20).

### 8.2 Vocabulary

- **display_no**: the display number people and agents share for a test within one Version (main or a Branch), stored
  as an Eval Case column. The Eval screen, the agent tools' arguments and people's citations all use it.
- **raw id**: the Eval Case's SEQUENCE PK, the join key of every internal persistent reference. Not exposed to people
  or agents. **It differs per Version**: copies of the same Eval Case get a new raw id on every fork, merge and revert.
- **case_key**: an Eval Case's identity across Versions, set once at creation and carried by every copy. Diff, merge,
  copies and result migration pair the same Eval Case across Versions by it. Not exposed to people or agents.
- **compact** (the action): runs automatically on delete (TI-C5); it has no handle of its own.

### 8.3 Invariants

#### TI-I16 · display_no is a stored column
- **Applies to**: display_no
- **Rule**: persisted on the Eval Case, never computed on the fly from id rank.
- **Why**: stability comes from persistence. "The Nth by id order" would shift everything below a deleted test — a
  reinvented positional index that breaks stable reference.

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalCase#displayNo` · `EvalCaseVersionService#copyRows` · `quvi-data/src/main/resources/db/changelog/v1.10.7/001-add-display-no-to-sql-test.xml`
- **Tests**: `EvalCaseForkCopyTest`
<!-- /generated -->

#### TI-I17 · display_no is unique within a Version
- **Applies to**: display_no
- **Rule**: unique per (Universe, Version, display_no). So **a number used on a Branch can differ from main's after
  merge** (TI-C4); conversations point at a case by its question.
- **Also**: no renumbering and no relaxing of the duplicate-registration predicate (TI-I59) are needed: ADR
  [0087](../adr/0087-tenancy-model-universe-over-sources.md) D10 forbids a source joining later (a changed source set is
  a different Universe, a fork), so two DB Sources' case sets never merge into one Universe. A one-source Universe
  already has unique numbers and a multi-source Universe is born with zero cases, so "one question, N answers in a
  Universe mixing dialects" does not arise.
- **Why**: people say "case 15 of this DB" without ambiguity. Global uniqueness would lose the friendliness of
  starting from 1 per Universe — suite-local is the intent. The unit is the Version because the same Eval Case has one
  row per Version.

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalCaseRepository#findByVersionIdAndDisplayNo` · `quvi-data/src/main/resources/db/changelog/v2.15.0/010-test-case-on-version-axis.xml`
- **Tests**: none
<!-- /generated -->

#### TI-I18 · New numbers are append-only
- **Applies to**: assigning a new test's display_no, including tests a merge adds to main
- **Rule**: only `max(display_no)+1` of that Version.
- **Why**: compact on delete (TI-I19) keeps numbers dense 1..N, so there are no gaps, and appending keeps density;
  insertion is never needed.

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalCasePortabilityService#insert` · `EvalCaseRepository#findMaxDisplayNoByVersionId` · `EvalCaseVersionService#nextDisplayNo` · `EvalCrudService#addEvalCases`
- **Tests**: `EvalCrudServiceDisplayNoCompactionTest`
<!-- /generated -->

#### TI-I19 · Deleting re-packs densely at once
- **Applies to**: display_no on screen
- **Rule**: always dense 1..N. A gap from deleting a middle case is **compacted at once, automatically** (order kept).
  So display_no is no stable reference across deletes: "15 = that test" holds only within a stretch without deletes.
  Density is per Version: a main receiving through merge a case a Branch deleted is packed by the same rule.
- **Why**: numbers without gaps are intuitive on screen, and the raw id carries the references that must stay stable
  (TI-I20), so display_no can stay presentation-friendly and dense.

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalCasePortabilityService#importCases` · `EvalCaseVersionService#applyDiff` · `EvalCaseVersionService#renumberDense` · `EvalCrudService#deleteEvalCases`
- **Tests**: `EvalCasePortabilityTest` · `EvalCasesRideTheVersionAxisTest` · `EvalCrudServiceDisplayNoCompactionTest`
<!-- /generated -->

#### TI-I20 · Persistent references use the raw id; display_no is an alias
- **Applies to**: every internal persistent or execution reference (result store, Workflow trace, result matching)
- **Rule**: joined by raw id. display_no is only a presentation and addressing alias: when an agent calls with
  display_no, the handler at once resolves it to the raw id within that session's Version. **A reference across
  Versions uses case_key**: the raw id differs per Version, the question can be edited, and display_no differs per
  Version, so none of the three can pair Versions.
- **Why**: this split makes compact a single UPDATE with no cascade — only the display_no column changes, while
  results and traces stay tied by id. Agents also never transcribe large raw ids.

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalCaseImpactService` · `EvalCaseVersionService#displayNosInVersion` · `EvalCaseVersionService#repointResults` · `ReadEvalStatusHandler`
- **Tests**: `EvalCasesRideTheVersionAxisTest` · `EvalCrudServiceDisplayNoCompactionTest`
<!-- /generated -->

### 8.4 Contracts

#### TI-C3 · Assigning a new number is serialized by the Universe row's lock
- **Applies to**: assigning display_no to a new test, and compact
- **Rule**: display_no = max(display_no within the Universe and Version) + 1 (1 for the Version's first test).
  Assignment and compact are serialized by a **pessimistic write lock on the Universe row**: no other assignment or
  compact can fall between reading max and saving. So the (Universe, Version, display_no) unique constraint is a
  backstop never reached, and there is no retry. The lock is per Universe, so registrations in different Universes do
  not block each other. Locks are taken in ascending universeId order (ADR 0164).
- **Why**: contention is removed, not absorbed. Deleting across several Universes calls compact on each, so a varying
  lock order would deadlock.

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalCaseVersionService#lockForDisplayNo` · `EvalCrudService#addEvalCases` · `EvalCrudService#deleteEvalCases` · `UniverseRepository#lockForDisplayNoAssignment`
- **Tests**: `DeleteTakesTheUniverseLockFirstTest` · `ImportOverwriteTakesTheUniverseLockFirstTest` · `NumberingReadsCommittedRowsAfterTheUniverseLockTest`
<!-- /generated -->

#### TI-C4 · Numbers in a merge
- **Applies to**: display_no when a merge changes main's Eval Cases
- **Rule**: display_no is not part of the diff; it is a display value within a Version, not Eval Case content. A case
  a merge adds to main gets main's next number (max+1), and gaps from cases the merge deleted are packed by compact (TI-C5).
- **Why**: numbers in the diff would put every Branch in conflict with every other merely because numbers differ.

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalCaseVersionService#applyDiff` · `EvalCaseVersionService#copyToVersion` · `EvalCaseVersionService#snapshotForDiff`
- **Tests**: `EvalCasesRideTheVersionAxisTest`
<!-- /generated -->

#### TI-C5 · compact(universeId, versionId) re-packs one Version
- **Applies to**: compact
- **Rule**:
  - sorts the Version's tests by current display_no and reassigns 1..N densely. Its only effect is UPDATE of that
    Version's display_no column; raw ids, results and traces do not change (TI-I20). Numbers shown must refresh after
    compact to match.
  - trigger: **automatic on every Eval Case delete that leaves a gap**, called right after the delete for each
    affected Version — an explicit delete on a Branch, and a merge that applies to main an Eval Case the Branch deleted.
    A Semantic Layer change never deletes an Eval Case: an Eval Case leaves main only when the merged Branch deleted it
    (`semantic_layer.md` §7). This keeps TI-I19.
  - no manual trigger: no operator tool.
- **Why**: by hand it would only rerun what delete already did.

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalCaseVersionService#applyDiff` · `EvalCaseVersionService#renumberDense` · `EvalCrudService#deleteEvalCases`
- **Tests**: `EvalCasesRideTheVersionAxisTest` · `EvalCrudServiceDisplayNoCompactionTest`
<!-- /generated -->

#### TI-C6 · Agent tools address cases by display_no
- **Applies to**: the case numbers agent tools take and return (`ReadEval`, `StartEvalRun`, `SubmitEvalAnswer`, the edit
  tools' affectedTests)
- **Rule**: input evalCaseIds is a list of display_no (omitted = every case of the Version). A tool resolves display_no to
  id within the Version it reads (the run's for an Eval Run, else the conversation's Branch or the active main); the
  response's case numbers also identify tests by display_no. No positional index is used.
- **Why**: display_no is the one number agents and people share (TI-I20).

<!-- generated: spec-links — do not edit -->
- **Code**: `AgentDrivenEvalRunService#start` · `EvalCaseVersionService#readVersion` · `ReadEvalStatusHandler`
- **Tests**: none
<!-- /generated -->

### 8.5 Intended asymmetries

#### TI-A5 · The raw id lives on, unexposed
- **Applies to**: the two identifiers of an Eval Case
- **Rule**: the raw id stays the storage PK and internal join key (TI-I20); only the people and agent surfaces hide it.
  Deleting re-packs display_no densely at once (TI-I19), so it is never a stable reference across deletes; the raw id
  carries those.
- **Why**: a deliberate duplication separating two stability needs — storage identity (immutable within a Version)
  and human/agent reference (re-packed to stay dense) — so they do not collide.

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalCase#displayNo` · `SuggestDeleteEvalCaseHandler` · `SuggestEditEvalCaseHandler`
- **Tests**: none
<!-- /generated -->

#### TI-A6 · Eval Cases ride the Version axis with a different identity scheme from the Semantic Layer core
- **Applies to**: Eval Case copies across Versions
- **Rule**: the Semantic Layer core keys a copy by (logical id, versionId), the copy carrying the original's logical
  id (`semantic_layer.md` §6). An Eval Case copy gets a new raw id per Version and carries case_key.
- **Why**: a composite key needs a non-empty versionId, but changesets fill no data (DL-I3), so old rows receive a
  Version only at the startup migration; a composite key would spread that migration over two releases. And the raw id
  is already the join key of results and the body store, so per-Version raw ids tie those
  references to their Version untouched (ADR [c4tq8w](../adr/c4tq8w-test-cases-ride-the-semantic-layer-version-axis.md)).

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalCase` · `EvalCaseVersionAxisMigration` · `EvalCaseVersionService#copyRows` · `EvalCaseVersionService#translateToVersion`
- **Tests**: `EvalCaseForkCopyTest`
<!-- /generated -->

#### TI-A29 · The agent sees every Eval Case; a hand-off only names cases
- **Applies to**: the Eval hand-off to the agent, and what the agent can see and run
- **Rule**: no selection fences the agent. `StartEvalRun`, `ReadEval` view `status` and the edit tools' affectedTests cover every
  case of the conversation's Version; the agent narrows a call with its own `evalCaseIds`. The hand-off from the Eval list and from a run's results opens the console conversation screen with a draft naming the picked cases in the tools' argument form
  (`evalCaseIds: [3, 7, 15]`, display_no) — the person reads, edits and sends it; nothing is stored on the session.
- **Why**: a fence hid cases the agent needs. A run after an edit asks for every affectedTests number, and a fence
  skipped the ones outside it without a word, so a regression there went unseen; a case a person named but the fence
  hid came back as not found, which the agent cannot tell from a missing case. The fence was there to keep a small
  model from losing its way in many cases; the tools now carry only counts and numbers until cases are chosen, so the
  agent reads only what it asks for.

<!-- generated: spec-links — do not edit -->
- **Code**: `AgentDrivenEvalRunService#start` · `EvalCaseImpactService` · `ReadEvalStatusHandler`
- **Tests**: none
<!-- /generated -->

### 8.6 Out of scope

- **Compact triggers** are settled in TI-C5 (automatic on delete only); §8 owns compact's
  *meaning* (the re-packing contract, TI-I19).
- **Carrying display_no beyond a Version**: no number unification or ordering across Version or Universe boundaries.
  display_no is unique per Version (TI-I17); identity across Versions is case_key.

## 9. Result Persistence & Version Lifecycle

> How executed runs and results *persist* and how they are tied to the Semantic Layer Version lifecycle (merge,
> delete). The first aim is to stop result data evaporating, so per-case state can be read without re-running.

### 9.1 Vocabulary

- **run**: one batch execution, one row, bound to the Semantic Layer Version it ran on.
- **result**: one test's result within a run, one row, tied by workflowId to that test's NL2SQL Workflow.
- **latest-per-test**: for one (Universe, Version), each Eval Case's most recent result — `max(id)`, the latest insert
  (runs accumulate, so a later run has larger ids).
- **run conditions**: the run-time settings that drove a run's verdicts — evaluation thresholds and caps, and **the
  model that produced responses**. They are global settings, so the values of the time cannot be recovered by a later
  query (TI-I58).
- **past-run view**: a query that designates one run and shows only its results. Its **population differs** from
  latest-per-test, and cases the run did not cover stay empty (TI-C11).
- **version chain**: the Versions reached walking up the source-Version link from one Version, nearest first. A Branch
  points at the main it forked from (or rebased onto); a main created by merge at that Branch; any other main (seed
  advance, revert) at the main that gave it its data — the previous main on advance, the target on revert. It ends at
  the first main and breaks at a deleted Version.

### 9.2 Invariants

#### TI-I21 · Results persist in Version scope
- **Applies to**: every run and the latest-per-test query
- **Rule**:
  - every run is bound to the versionId it ran on, and latest-per-test is per (universeId, versionId). One Version's
    query never mixes other Versions' or other users' runs. A result points at the Eval Case row (raw id) in its run's Version.
  - a run naming no Version is bound to **main as it is when the run is created**; no run has an empty versionId.
  - old runs left without a versionId from before this rule are attached by a startup migration to **the main that was
    ACTIVE when the run started** (if deleted, the surviving main before it; if none precedes, the oldest main), and
    their results re-linked by case_key to that main's Eval Cases. Before attachment such a run appears in no Version's
    query. The exception is a Universe with no main: the run stays empty, visible only to unversioned queries, until a
    main exists and the same migration attaches it.
  - **persistence always follows this scope**: no run is moved to any Version (the migration fills a gap). Display's
    chain fill (TI-I25) and the previous-run coordinate (TI-I26) are explicit exceptions, and even they move no row.
- **Why**: the page and ReadEval view status must see state for the Version being edited, or the edit-verify loop breaks; a
  version-blind latest passes another Semantic Layer state's results off as this edit's. main is a moving pointer: left
  empty, a result reads as that of a main it never ran on once main advances — what TI-I25 prevents.

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalRunService#latestResultRowsPerTest` · `EvalRunService#startRun` · `EvalRunVersionAxisMigration`
- **Tests**: `EvalRunResultVersionScopeTest` · `UnversionedRunsAreNotCurrentOnANewMainTest`
<!-- /generated -->

#### TI-I22 · Merge does not move runs
- **Applies to**: a Branch's runs when it is merged (whole or partial)
- **Rule**: they stay on the Branch and are not deleted when the Branch row closes. The new main sees them as baseline
  through the version chain (TI-I25). Before the Branch closes, its results are re-pointed by case_key to the new
  main's same Eval Case rows, because closing deletes the Branch's Eval Case rows. An Eval Case absent from the new main
  (the Branch deleted it, or a partial merge did not choose it) loses its case, as on delete.
- **Why**: a run records that it ran on that Version. Moving it to the new main creates runs the new main never had,
  and cuts the new main off from results accumulated on the old — the same distortion copying would make.

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalCaseVersionService#repointResults` · `EvalRunService#relinkResultsToVersion` · `SlMergeService` · `SlVersionDeletionService#retireMergedBranch`
- **Tests**: `EvalCasesRideTheVersionAxisTest` · `EvalRunsFollowTheVersionLineageTest`
<!-- /generated -->

#### TI-I23 · Deleting a Version cascades its results
- **When**: a Version's rows are removed
- **If all**:
  - the Version is a Branch closing by merge
- **Then**: delete only its definition data; its runs stay (TI-I22)
- **Otherwise**: delete its runs, results and related text store first, then its Eval Cases (body text store and tool
  limits included). A person deleting a closed Branch row takes its runs too, and the version chain breaks there, so
  the new main no longer sees results beyond it
- **Why**: versionId is a logical reference with no enforced FK, so no RDB cascade applies; explicit cleanup is the only guarantee.

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalCaseVersionService#deleteByVersion` · `EvalRunService#deleteRun` · `EvalRunService#deleteRunsByVersionId` · `SlVersionDeletionService`
- **Tests**: none
<!-- /generated -->

#### TI-I24 · A result that has a workflow keeps its handle
- **Applies to**: every result whose answer came from a Workflow
- **Rule**: it persists its workflowId. An agent-driven result has none (TI-C21).
- **Why**: to drill into a finished run's failure with GetWorkflowTrace *without re-running*; a re-run makes a new
  workflowId and loses the past execution's trace.

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalRunService#updateResultById`
- **Tests**: `EvalRunResultVersionScopeTest`
<!-- /generated -->

#### TI-I25 · Unrun cases are filled from the version chain — display only
- **When**: a Version (versionId; empty = the current main) is queried and an in-scope case has no result in it
- **If all**:
  - a Version in the version chain has a result for the case
- **Then**: fill it from the nearest such Version (within one Version, the latest wins), paired to this Version's case
  by case_key (the raw ids differ), with origin baseline
- **Otherwise**: show it as never run (TI-C10)
- **Also**:
  - origin tells the source: current = run on the queried versionId, baseline = filled. When both exist, current
    wins. No chain (an empty source Version, as on the first main) means no fill.
  - **ReadEval view status and the page-entry results query apply the same rule**, so page and bot see the same results
    (paired with TI-I14).
  - a carve-out of TI-I21 for display only: no run or result is moved or copied (persistence stays in Version scope).
    Unrelated to the delete cascade (TI-I23): that is persistence, this is display.
  - a main created by merge sees the Branch's and older mains' results as baseline until it has runs of its own; it
    never shows results it did not run as current.
  - Starter Question's gold judgment (`starter_question.md`) reads the last judgment through the same chain.
- **Why**: a freshly forked Branch has zero runs and looked entirely unrun, contradicting what people saw on
  the page. Showing base results as baseline, with origin signalling "this Version's edits are not yet verified",
  keeps both consistency and honesty. The nearest wins because a later result from a farther Version did not go
  through the edits this Version took in.

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalRunService#ancestorsOf` · `EvalRunService#getLatestResultsPerTestWithBaseline` · `GoldEvalCaseLookupService` · `ReadEvalStatusHandler`
- **Tests**: `EvalRunResultVersionScopeTest` · `EvalRunsFollowTheVersionLineageTest` · `GetTestStatusNamesWhereEachResultCameFromTest` · `MainCommitsKeepTheVersionChainTest`
<!-- /generated -->

#### TI-I26 · The previous-run coordinate follows the version chain
- **Applies to**: the previous run a run is compared against (`ReadEval` vsPrevious)
- **Rule**: the run completed before this one in the same Version **on the same run level**; if none, the
  first such run met walking up the version chain, nearest first. An unversioned query starts from the current main.
  Only COMPLETED runs count. A run with no run level compares with runs that had none.
- **Why**: the first run after editing the Semantic Layer should compare with the forked main's last run — that answers
  "did the edit help", and same-Version-only has nothing to compare with right then. A cancelled or errored run is
  partial and would read as a regression.

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalRunService#ancestorsOf` · `EvalRunService#effortPresetOf` · `EvalRunService#findPreviousCompletedRunId` · `ReadEvalStatusHandler`
- **Tests**: `EvalRunsFollowTheVersionLineageTest` · `EvalRunsOnABranchCompareAlongTheVersionChainTest` · `PreviousRunWithNoRunLevelOnOracleTest`
<!-- /generated -->

#### TI-I58 · A run snapshots its run conditions
- **Applies to**: every run
- **Rule**: it persists with itself the run-time conditions that drove its verdicts — evaluation thresholds and caps, the
  names of the Eval Profiles used, and for an agent-driven run the client that answered (TI-I102). The run level is the
  run row's own column (`effort_preset`), not a snapshot field — TI-I26 filters on it.
- **Why**: when two runs' accuracy differs, *what differed* is the conclusion. Conditions are global settings, so a
  later query yields only *now*, never *then*. A comparison without conditions is guessing, not observation.

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalRunService#readRunConditions` · `EvalRunService#startRun`
- **Tests**: `RunHistoryRowCarriesRunLevelTest`
<!-- /generated -->

#### TI-I94 · A run judges every Eval Case whose Pass level is at or below its run level
- **Applies to**: a completed run with a run level, and the Eval Cases it ran that set a Pass level
- **Evaluation**: first matching row, top to bottom, over the judged cases — those whose Pass level is the run level
  or below it (none < low < medium < high)

| # | Condition | judge |
|---|---|---|
| 1 | no judged case | no cases |
| 2 | a judged case is Fail or has no verdict | Fail |
| 3 | a judged case is Grain, Range or Undecidable | needs review |
| 4 | otherwise | Pass |

- **Also**:
  - a case whose Pass level is above the run level is counted for reference, never judged. A case with no Pass level
    is never counted.
  - the Pass level is an authored field of its Version: it follows fork, merge, diff, revert and Semantic Layer
    export and import like the other authored fields, and is set by editing the case, by import, or by applying a
    Suggestion. Only the four level names are saved; a stored value that is not one is read as empty.
  - the verdict reads each case's Pass level as it is now. Per level, a Version's standing is the latest completed
    run on it on that level, with its level verdict and average time.
  - the Eval Case list groups by Pass level as a classification axis (TI-I9).
- **Why**: a pass rate cannot say whether a faster level is good enough; a list of questions each level must answer
  can. The judgment is cumulative because a more careful level must not lose what a faster one answers — a high run
  failing a low case is a regression, not a trade-off. Fixed levels make "low" mean the same thing in every deployment
  and every Eval Case (ADR dyrhyv).

<!-- generated: spec-links — do not edit -->
- **Code**: `EffortPresetVerdictService` · `EvalCaseClassificationService#classify` · `EvalCaseVersionService` · `EvalCrudService#passLevelOf`
- **Tests**: `EffortPresetVerdictIsCumulativeTest` · `EvalCaseSheetFormatTest` · `RunPageLevelRowIsTheLatestCompletedRunTest`
<!-- /generated -->

#### TI-I60 · A finished run leaves no unjudged rows
- **When**: a run is finalized (COMPLETED / CANCELLED / ERROR)
- **Then**: fail its remaining pending rows and recompute the run's pass/fail from its result rows; leave the three
  axes (result, time, Trajectory) NULL — not failed, but unmeasured for want of a verdict — and fill the reason only
  when empty (an earlier diagnosis is more specific)
- **Otherwise**: a pending row stays pending only while its judging is awaited
- **Also**:
  - only cases that **expected SQL and got a clarification** are settled here. A case declaring clarification as its
    outcome kind is already settled by kind match (§10.2, TI-I34), so every row settled here is itself a deviation.
  - a finalized run's result is mutable **on this path only**: when the verdict of an answer whose judging was still
    running comes in after the run was finalized, that one row is overwritten with it and the run's counts recomputed.
    No other path rewrites a finished run's results: a re-run creates a **new run** and the past run stays.
  - a run a dying process leaves RUNNING is finalized as ERROR by TI-I92, so its pending is settled the same way.
    Every path (normal end, stop, exception) finalizes.
  - a case the stop (TI-I57) came before is not judged and leaves no row; it counts as not judged.
- **Why**: while no settling path existed, pending sat forever in a third column, neither pass nor fail, outside the
  accuracy denominator: the same SQL syntax error went uncounted when it ended in a clarification and became Fail when
  it ended in a retry. Finalizing a run is an event the server surely knows, and one trigger covers every way a
  pending row can be left behind. A settled Fail is not a verdict but a record that *no answer came*.

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalRunLifecycle#confirmPendingAsFailed` · `EvalRunLifecycle#finishRun` · `EvalRunLifecycle#markCancelledIfRunning`
- **Tests**: `EvalRunPendingFinalizationTest`
<!-- /generated -->

#### TI-I92 · A run whose execution is gone is finalized as ERROR
- **When**: an instance starts, and every sweep interval after that (5 minutes by default)
- **Applies to**: RUNNING runs
- **Evaluation**: first matching row, top to bottom

| # | Condition | finalize |
|---|---|---|
| 1 | the instance is starting **and** the operator set its instance id (DEP-D15) **and** the run's owner is this instance **and** it started before this process **and** no answer was ever claimed on it | yes, as ERROR, at once |
| 2 | another process that is still live owns it | no |
| 3 | its last activity (the latest start among the turns of its saved results, and for an agent-driven run its last claimed answer; the run's start when there is none) is older than twice the per-case hard limit | yes, as ERROR (TI-I60 settles its pending) |
| 4 | otherwise | no |

- **Also**: a run records the process that starts it (instance id and boot id) as its owner. Row 1 has the same ground
  as CV-I13 row 2. A run another live process owns is left to that process however long it goes without saving
  (row 2). A live run keeps claiming and saving answers, so its last activity keeps moving. Row 3 and "still RUNNING"
  are decided in the one statement that finalizes, so a result or a finalization the owner commits meanwhile is not
  overwritten (DEP-D17). The price of row 3: a run that died just now is finalized only after twice that limit, and a run whose owner is not recorded
  that waits longer than that without saving is finalized wrongly; it writes its own status again when it ends.
- **See**: TI-I57 · TI-I60
- **Why**: a restart left the runs it cut RUNNING for good: the run history showed them running, retention skipped
  them, and their pending rows were never settled.

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalRunRepository#closeIfIdle` · `EvalRunRepository#findByOwnerInstanceAndStatus` · `EvalRunService#markError` · `EvalRunService#markErrorIfIdle` · `EvalRunService#startRun` · `InstanceRegistry#isLive` · `OrphanedRunSweeper#sweep`
- **Tests**: `OrphanedEvalRunSweepTest` · `OrphanedRunSweeperTest` · `PreviousProcessLeftoverSweepTest`
<!-- /generated -->

#### TI-I82 · Run-to-run comparison pairs by case_key — display only
- **When**: one run's results are compared with a baseline
- **Evaluation**: first matching row, top to bottom

| # | Condition | compare |
|---|---|---|
| 1 | a person picked a run (of any Version or Branch — an explicit designation, as in past-run view) | with that run |
| 2 | a person chose main's latest results as the baseline | with that Version's latest-per-test, chain fill included (TI-I25) |
| 3 | otherwise | with the previous run (TI-I26) |

- **Also**: each paired case is one of worse, better, same, changed (verdict differs within one grade), one side only,
  and no verdict. Grades: Pass > Grain·Range·Undecidable > Fail (a result failing the time or Trajectory axis is Fail);
  a pair with a side lacking a verdict counts in no direction. A result whose Eval Case row was deleted pairs with
  nothing and stays one side only. No run or result is moved or copied — the same display carve-out as TI-I25.
- **Why**: results point at Eval Case rows of their run's Version, and the same Eval Case has a different raw id per
  Version; pairing by raw id silently drops cases from comparisons across a fork or merge. The browser does not receive
  case_key, so the server pairs.

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalRunCaseComparisonDto` · `EvalRunComparisonService#compareCases` · `EvalRunService#findPreviousCompletedRunId` · `EvalRunService#lineageLatestResultRows`
- **Tests**: `RunComparisonPairsCasesByCaseKeyTest` · `TestToolsKeepEveryVerdictTest`
<!-- /generated -->

#### TI-I83 · A flip changed twice or more in the Version's last five runs
- **Applies to**: one case's verdicts in the same Version's last five runs (this run and the four completed runs before it)
- **If all**:
  - its verdict changed between consecutive runs two or more times, skipping results without a verdict
- **Then**: classify the case as a flip
- **Otherwise**: it is not a flip
- **Why**: one change is a regression or improvement candidate; going and coming back is per-run wobble, and without
  telling them apart wobble reads as regression. Only the same Version, because a Branch is edited in place and that
  is the only ground for "ran on the same Semantic Layer".

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalRunComparisonService#FLIP_WINDOW` · `EvalRunComparisonService#changesIn` · `EvalRunComparisonService#earlierOnSameVersion` · `EvalRunComparisonService#flipsOf`
- **Tests**: `CaseHistoryFlipsTest` · `RunComparisonPairsCasesByCaseKeyTest`
<!-- /generated -->

#### TI-I84 · A case's verdict history follows the version chain
- **Applies to**: an Eval Case's list of recent verdicts
- **Rule**: only results of runs on its Version and that Version's chain (the chain of TI-I25 and TI-I26). Runs on
  sibling Branches are excluded even with the same case_key.
- **Why**: sibling Branch results arose on edits this Version never went through; mixed in, they read as changes this
  case did not undergo.

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalRunComparisonService#caseHistory` · `EvalRunService#ancestorsOf`
- **Tests**: `RunComparisonPairsCasesByCaseKeyTest`
<!-- /generated -->

#### TI-I89 · A run keeps where its settings were: a read-only copy of the Branch it started on
- **Applies to**: an Eval Run that starts on a Version, and the question "what changed in the settings between two runs"
- **Rule**:
  - the settings a run ran with are the content of one Version, recorded as the run's `settingsVersion`. A run on a
    main commit points at that commit (a commit is never edited). A run on an open Branch (ACTIVE or PR_OPEN) points
    at a read-only copy of the Branch made when the run started, because a Branch is edited in place.
  - the copy is a Version of status SNAPSHOT, made by the same copy as a fork and carrying the Branch as its source.
    It is in no list of Branches and cannot be edited, merged or opened as a PR.
  - when the Branch has not changed since the latest copy (their Branch diff is empty), the run points at that copy:
    copies grow with the edits between runs, not with the number of runs.
  - what changed between two runs is the Branch diff of their two Versions — the same items and field changes, over
    the same coverage (Semantic Layer, context, Eval Cases, settings). If either run has no record (it ran before
    this rule, the copy failed, or the capture is switched off) the answer says which run has none; it never reads as
    "nothing changed".
  - the run also records where it ran: the Branch (name, version) and the commit that Branch forked from, or the main
    commit itself. This is written when the run starts, because a fork point changes at a rebase and a Branch can be
    merged or deleted. A run from before the record is read from the rows that remain and says it was not recorded;
    the Branch's present state (open, PR open, merged and into which main commit, closed, deleted) is read when asked.
    A diff between two runs says where each ran, and says so when their fork points differ — the changes that came in
    from the fork point in between are then in the diff too.
  - a copy no run points at is deleted. A copy younger than ten minutes is left alone, because its run may not have
    written the pointer yet.
  - recording is best-effort: a failure never stops the run.
- **See**: TI-I82 · TI-I26
- **Why**: a Branch is a workspace edited in place, so after the second edit nothing remembers the state the first run
  saw, and the only moment that state exists is when the run starts. Main commits are immutable and need no copy.
  Reusing the Branch diff means reviewers read the same view they already know, and the diff covers whatever the Branch
  diff learns to cover.

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalRunComparisonService#settingsDiff` · `RunOriginService` · `RunSettingsSnapshotService`
- **Tests**: `EvalRunCloseKeepsTheStartRecordTest` · `RunSettingsSnapshotTest`
<!-- /generated -->

### 9.3 Contracts

#### TI-C7 · ReadEval view status returns verdicts without re-running
- **Applies to**: the `ReadEval` view `status` tool (TI-C24)
- **Rule**:
  - without a run coordinate: latest-per-test for every case of the session's versionId, the cases being that
    Version's copies.
  - the body is counts per verdict and **every case number per verdict** — no cap, no paging. Undecidable splits
    numbers by reason kind; a case in two kinds is in both.
  - state names are the same for both populations: the five verdicts, notJudged, and notRun (latest only).
  - a case with no result on the Branch is filled from base (TI-I25), and the response states each number's source:
    this Version's latest run, an earlier run of this Version, or borrowed from the chain (with the Branch name of the
    Version that produced it). "Latest run" is decided from this Version's results only.
  - display_no rules are the agent tools' (TI-I20, TI-C6).
  - **cases are chosen by evalCaseIds, evalCaseRange, or both.** evalCaseRange is a string of display_no ranges (`"1-50"`, `"1-32,34-52,60"`)
    that the handler expands into the same list; display_no is dense (renumbered on delete), so a consecutive span is
    the natural way to name many cases. The 50-case cap applies to the merged list, and the rejection names evalCaseRange as
    the way to split.
  - **case content is carried for chosen cases only.** For each case chosen by evalCaseIds: current question, current
    gold SQL, verdict, pred, reason, workflowId (the GetWorkflowTrace drill-down handle), and the result-comparison
    settings that actually apply (whether case-set or global, and the value). When the gold used for the verdict
    differs from the current gold, that alone is shown separately; a date template resolved to that day's value and the
    pre-execution rewrite comment do not count as different. On request, questions for the whole population, run or
    not, as {number: current question} — so this tool answers "what cases exist" and "how many are about X", and there
    is no separate case-list tool.
  - **a run coordinate changes the population to that run.** Only that run's results show; no version scope, no chain
    fill (TI-I25) (the same as past-run view, TI-C11). Cases the run did not judge are notJudged,
    a **state distinct** from notRun (never executed). The denominator is the run's target count; cases deleted since,
    and items without even a result row, have unknown numbers and are given as counts only. Questions and gold SQL are
    those recorded in the run; of the result-comparison settings, only the global values are the run's — a run keeps no
    per-case values, so case values are current ones, and the response says so. Without a coordinate, the bullets above
    hold. Case choice, question list and drill-down handle work alike in both populations, and **the response states
    which population it answered** (TI-C8).
- **Why**: given counts and numbers only as an item list, the agent counts items itself and, missing pages or counting
  a two-kind case twice, reports unfounded numbers. Question and gold SQL are attributes of the case, not results of a
  run: tied to results, unrun cases leave only numbers, so list questions get answered from a part, and run cases show
  the wording of the time, not the edited one. notRun guards one thing, "no result is not pass"; hiding questions is not
  its intent. Counting template values and the comment as different would tag every unedited case and hide "cases
  edited since". Latest is this Version's own because a later run elsewhere in the chain would make this Version's
  latest result read as stale. Comparing two runs, notJudged vs notRun separates *passed* from *not run*; merged, a
  comparison involving a partial run goes silently wrong. A finished run ended with its own target range, a fact the
  querier's situation does not move. To narrow, pick the cases **as explicit arguments**, so the narrowing shows in
  the call.

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalCaseVersionService#displayNosInVersion` · `EvalResultShape` · `EvalRunService#getLatestResultsPerTestWithBaseline` · `ReadEvalStatusHandler`
- **Tests**: `GetTestStatusCarriesCaseTextTest` · `GetTestStatusNamesWhereEachResultCameFromTest` · `GetTestStatusRunCoordinateTest` · `TestToolsKeepEveryVerdictTest`
<!-- /generated -->

#### TI-C8 · Scores are not one number — each place has its own population
- **Applies to**: the places that state an accuracy
- **Rule**: they can state different values, **and that is normal**; do not try to unify them. Two populations —
  *latest-per-test of the Version* and *one run* — answered in three places:

  | Where | Population | Moment |
  |---|---|---|
  | `ReadEval` view `status` (no run coordinate) | every case of the session's Version | latest-per-test |
  | `ReadEval` view `status` (run coordinate) | that run's targets | that run |
  | Eval's **run history** accuracy, and the **run history query** | that run's targets | that run |

  - **Eval states no "current overall accuracy"**; a score it shows is always *some run's* score.
  - run-history accuracy's **denominator is the run's target count (Total)**. Items without a verdict (cancelled,
    partial save failure, unconfirmed) are counted separately as **no verdict** — neither as pass nor hidden (like TI-C10).
- **Why**: latest-per-test gathers results from different runs, while a run's score counts only that run's targets at
  that moment, so nothing can make the numbers equal. The guarantee is not one standard
  but that *the display itself shows which population a number is*. A "current overall" stated with the case list
  would read as mixed with filter and page scope, and make a third value sharing only a name with the bot's number.

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalResultShape#successRate` · `ReadEvalRunsHandler` · `ReadEvalStatusHandler`
- **Tests**: `GetTestStatusRunCoordinateTest` · `TestToolsKeepEveryVerdictTest`
<!-- /generated -->

#### TI-C9 · "Last known state" does not confirm the current edit
- **Applies to**: latest-per-test on the Eval page and in ReadEval view status
- **Rule**: latest-per-test is a more recent run's result, not the result of the current uncommitted edit; confirming an
  edit needs a new run — an Eval Run on that Branch (ReadEval view status signals borrowed results by their source). The page means the same: the selected
  Version's last known state. That each case's source run differs is **told per case**: a case not from the latest run,
  and a case filled from base (TI-I25), is marked as such.
- **Why**: keeping only the latest run's results and hiding the rest would, after a partial run (only selected cases),
  erase other cases' last results wholesale so they look never-run, and narrow the status filter's population to that
  run. The screen must answer "which rows are this run", not "show only this run".

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalRunService#getLatestResultsPerTestWithBaseline` · `ReadEvalStatusHandler`
- **Tests**: `GetTestStatusNamesWhereEachResultCameFromTest`
<!-- /generated -->

#### TI-C10 · Never-run cases are marked as such
- **When**: an in-scope test has never run in the current Version or anywhere in its chain (TI-I25)
- **Then**: show it as not run (ReadEval view status: notRun)
- **Otherwise**: show its result
- **Why**: no result must not be mistaken for pass.

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalResultShape` · `ReadEvalStatusHandler`
- **Tests**: `GetTestStatusCarriesCaseTextTest`
<!-- /generated -->

#### TI-C11 · Past-run view — display only
- **When**: a past run is designated (a person's choice, or a caller's coordinate argument)
- **Then**: show only that run's results in the case list and skip latest-per-test meanwhile; a case without a result
  in that run stays "no result" — the gap is never filled with the latest
- **Otherwise**: show latest-per-test (TI-I21, TI-I25)
- **Also**:
  - **the same rule holds on screen and in tool queries**; only the designator differs. Designation is always an
    explicit act, never a default, so this is a **display carve-out** like TI-I25, and persistence stays TI-I21: no run
    or result is moved or copied.
  - **the past-run view has an address**, so a link lands on it (the agent's open-in-Eval link included). Eval has no second way of its own to designate it: that would make two places for one job. **A tool's coordinate
    argument does not add such a place**: it is an axis another channel attaches to its own query, not a second way on
    the same screen.
  - **designation is visible, and clearing it is also explicit.** A designated run is a list filter: one `run=`
    value whose cases the server resolves, never the run's case numbers copied into the number filter (UX-I23). It is
    seen and cleared the way other filters are, not in a way of its own.
  - a designated run **does not follow version scope**: a run from another Branch can be chosen.
  - **a run's Eval Case opens on the run's own Version**, wherever the person stands. An Eval Case's number and question in
    a run's view lead to that Version's Eval Case with that run designated; when that Version no longer holds it (its
    Branch merged, closed or deleted), to the Eval Case row the result now points at (TI-I22). Only an Eval Case no Version
    holds has no link, and the row says so. The address names that Version explicitly; an address without it reads the
    active Branch (TI-I14).
  - **on a Version other than the active Branch, that page is a look back, not a version selector**: read-only (no edit
    or delete handle), with a visible line naming the Version as the run history names it and saying it holds the
    run's result, not the Version the person is on. Writes stay on the active Branch (TI-I14).
  - acting on a run's Eval Cases (narrowing the Eval Case list to them) acts on the active Branch's
    same Eval Cases. When the active Branch holds none of them, that act is unavailable and the screen says why,
    naming the run's Version and the active one.
- **Why**: the purpose is *to see that execution again as it was*; mixing two sources hides which row came from which
  run. The ban on a second way to designate targets undo places splitting *within one screen*. Designation is a non-default
  state ("what I see is not the latest"): without a mark it is misread as latest, and without a way to clear it,
  refresh is the only exit; a dedicated state of its own would split the undo place from the filter. The run's case numbers
  in the address would grow with the run, which a list address must not carry. Enforcing Branch boundaries on a look
  back at "what passed or failed before, and how" would make history after a fork or merge unreachable; an explicit
  designation differs from the *silent* cross-Branch leak TI-I14 prevents. A finished run is a record: opening its Eval
  Case only through the active Branch made a run of an unmerged Branch reachable from that Branch alone. Its Version is
  shown read-only because a write or run there would bypass the Branch everyone else follows.

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalRunComparisonService#compareCases` · `EvalRunService#getRunResults`
- **Tests**: `EvalCaseSearchServiceTest` · `GetTestStatusRunCoordinateTest` · `RunComparisonPairsCasesByCaseKeyTest`
<!-- /generated -->

#### TI-C12 · The run history query
- **Applies to**: the run history query
- **Rule**:
  - recent runs, newest first. Per row: **run coordinate**, time, Version run, **run conditions** (TI-I58) and summary
    (targets / judged / passed / accuracy). The denominator is the target count, with no-verdict items given
    separately (TI-C8). Paginated, defaulting to a few recent runs: the retention cap is not the list's cap.
  - a row carries no question text, failure reason or trace handle.
  - the list **does not follow version scope**, for past-run view's reason (TI-C11).
- **Why**: list size must not grow with case text, and the same content assembled by two queries would split the
  drill-down path.

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalRunService#findNotPassedTestsByRunIds` · `EvalRunService#listRunSummaries` · `EvalRunSummaryDto` · `ReadEvalRunsHandler`
- **Tests**: `RunHistoryRowCarriesRunLevelTest` · `RunHistoryRowNamesItsVersionTest` · `TestToolsKeepEveryVerdictTest`
<!-- /generated -->

### 9.4 Intended asymmetries

#### TI-A11 · version_id and workflow_id are logical references, with no enforced FK
- **Applies to**: the Version and Workflow references of runs and results
- **Rule**: neither column has an FK constraint. Integrity comes from TI-I23's explicit cascade.
- **Why**: avoids conflict with Workflow and Version delete cascades and lets the application control cleanup order —
  the same pattern as the NL2SQL execution results and the duplicate-judgment store pointing at Workflows.

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalRun` · `EvalRunResult` · `EvalRunService#deleteRunsByVersionId` · `quvi-data/src/main/resources/db/changelog/v1.12.1/001-test-run-version-workflow-tracking.xml`
- **Tests**: none
<!-- /generated -->

### 9.5 Out of scope

- **A comparison tool for agents**: the harness gives agents no tool returning the comparison of two runs; the agent
  gets each run's materials by query and compares them itself, because a tool schema ships on every turn, used or not (ADR 0124). The Eval screen reads the same pairing with a
  GET query (TI-I82); a screen query has no per-turn cost.
- **Backfilling existing QUVI_BOT agents**: new query tool rows (ReadEval view status, ReadEval view runs) are seeded at boot
  (per-row upsert) and included in a new setting's QUVI_BOT Node config, but not added to an *existing* setting's Node
  tool list; the operator adds them to the Node config (a deployment note). Automatic backfill would
  change a tool list an operator curated.

## 10. Multi-turn

> A multi-turn case is authored here with its follow-up turns and per-turn gold. An agent-driven run answers a case
> with one submitted SQL, so it leaves a multi-turn case out (TI-C20).

### 10.1 Purpose / Why

A single-turn Eval checks only "question → SQL → result". Real conversations continue after `ExecuteSql` with
follow-ups that refer to the previous result ("only the top 3 of those"), and an ambiguous utterance gets a
clarification back. A multi-turn case records such a conversation with the gold of each turn. Whether to refuse an
unrelated utterance is the agent's call on whether to call quvi-data, and is not on this seam.

### 10.2 Vocabulary (multi-turn)

- **turn-0**: a case's initial utterance — the existing question and gold SQL. Undeclared, it expects SQL; a per-case
  opt-in declaration exists (TI-I43). No migration.
- **follow-up turn**: an utterance after turn-0 — {question, outcome kind, gold SQL?, Trajectory?}. Only SQL-expecting
  turns need gold SQL; clarification-expecting turns have none. A case's list is stored as a JSON array in the text store.
- **outcome kind**: the kind of reaction an utterance produced. **Three kinds are classified and two can be declared**;
  `ERROR` is actual-only. Undeclared = SQL.

  | Kind | What it is | Signal (from the response alone) | gold |
  |---|---|---|---|
  | **SQL** `PRODUCES_SQL` | made and executed SQL | status `TASK_STATE_COMPLETED` **and** at least one data SQL item | required (the comparison baseline) |
  | **Clarification** `ASKS_CLARIFICATION` | asked the user back because the utterance was ambiguous | status `TASK_STATE_INPUT_REQUIRED` | none |
  | **Error** `ERROR` | execution failed, or ended without data SQL | everything else (even with agent text) | — (**actual only**, cannot be declared) |

- **data SQL item**: an item among the response's SQL items that is not a document lookup (failed ones included — an
  attempt made SQL). A document lookup is an item too, but it reads evidence; it does not produce SQL.
- **multi-turn case**: a case whose follow-up turns are not empty. An empty list is a single-turn case.

### 10.3 Invariants (multi-turn)

#### TI-C13 · Outcome kinds are classified by a fixed priority
- **Applies to**: classifying one turn's response into an outcome kind
- **Evaluation**: first matching row, top to bottom

| # | Condition | classify |
|---|---|---|
| 1 | status `TASK_STATE_INPUT_REQUIRED` | ASKS_CLARIFICATION |
| 2 | the execution failed | ERROR |
| 3 | status `TASK_STATE_COMPLETED` **and** at least one data SQL item | PRODUCES_SQL |
| 4 | otherwise | ERROR |

- **Also**: the priority is a contract. **No row reads the response text**: a turn that ended in agent text without data
  SQL is ERROR even if it read a document, and a 0-row result is PRODUCES_SQL (whether that 0 is right is the Result axis's
  to say). Refusing an unrelated question is not a kind: whether to call quvi-data is the orchestrator's decision, and a
  question that reaches quvi-data is answered with SQL or a clarification.
- **Why**: clarification precedes failure because awaiting a clarification is not a completed state. Putting a 0-row
  result or a SQL-less answer into words is the job of the orchestrator writing the answer; quvi-data emits data-surface
  results. A natural-language ending as a kind would make quvi-data's regressions lock that speech
  (ADR [wnvaek](../adr/wnvaek-agent-test-drops-natural-language-outcome-kinds-zero-rows-and-sqlless-answers-are-the-orchestrators.md),
  [ivxzbl](../adr/ivxzbl-quvi-does-not-write-the-answer.md)).

<!-- generated: spec-links — do not edit -->
- **Code**: `Nl2sqlSqlItem#isDocumentIndexItem` · `OutcomeType`
- **Tests**: none
<!-- /generated -->

#### TI-I29 · A case passes only if every turn passes
- **Applies to**: a multi-turn case's verdict
- **Rule**:
  - case overall = AND of every turn's overall (all of TI-I34's axes); one failing turn fails the case. Top-level
    display fields hold the last executed turn; per-turn summaries go in the per-turn results.
  - **the five verdicts are not folded** (SE-I75). Folding turns' Result verdicts to the case: any Fail → Fail;
    otherwise Undecidable over Grain over Range; Pass only when all are Pass. Case results, history and run summaries
    carry this verdict along with the overall; Grain, Range and Undecidable are overall false but **counted in their own
    column, not as failures** (the run summary's pass/grain/range/undecidable/fail; the accuracy denominator holds all
    five, the numerator only Pass).
- **Why**: the conversation scenario passes only if the whole multi-turn chain holds. Folded to two, the verdict axis
  becomes void (ADR 0150).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: `EvalRunServiceTurnResultsPersistenceTest`
<!-- /generated -->

#### TI-I31 · Follow-up turns are text-store JSON, with no table
- **Applies to**: storing follow-up turns
- **Rule**:
  - JSON in the text store, with no table or FK. Adding an outcome kind or an optional gold to the turn shape only adds
    JSON keys, never a schema change (undeclared = SQL, backward compatible). An empty list is stored as null.
  - **a stored kind name that cannot be declared is read as undeclared** — in the turn-0 declaration, in follow-up
    turns, and in a run result's turn summaries alike; that turn is graded as SQL. Such a name never makes a case or a
    result unreadable.
  - **a SQL turn with empty gold is not removed from the conversation; it fails with a "no Gold SQL" reason.** Authoring
    validation never accepts such a turn, so what reaches here are old turns that became SQL by the bullet above.
- **Why**: it follows the text-store split-storage rule that bans CLOB/JSON mapping (DL-I6) and removes parent-child
  FK and cascade burden; turns are always read with their parent case. A kind name sits inside a text-store JSON
  fragment that no changeset reaches, and a read failing on it would drop the case's follow-up turns whole and silently
  demote it to a single turn. Removing an empty-gold turn could let a silently shortened conversation pass, and sending
  it to the executor without gold fails with an unrelated execution error.

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalComparisonService#requireGold` · `EvalCrudService#parseFollowUpTurns` · `EvalCrudService#serializeFollowUpTurns` · `OutcomeType#parse`
- **Tests**: `EvalCrudServiceMultiTurnTest` · `EvalRunServiceTurnResultsPersistenceTest`
<!-- /generated -->

#### TI-I32 · Per-turn previews persist; the result view reads turn by turn
- **Applies to**: per-turn results and the result view of a multi-turn case
- **Rule**:
  - each turn's result holds that turn's gold and pred execution previews (head 5 + tail 5) and row count, persisted
    in the per-turn results — **TI-I6's cap applies per turn**, never all rows.
  - the result view lets a multi-turn case be read **turn by turn**, each turn with its own gold and pred SQL and
    result tables. Turn-0's SQL belongs to turn-0 only, never repeated with a later turn. What the view shows for the
    case as a whole (the SQL, result tables and response text) is **turn-0's** (top-level display fields are the last
    turn per TI-I29 and would not match, so the view reads the first per-turn result).
  - the run download (CSV, XLSX) writes one row per turn, and each row's question, SQL, verdicts, reasons and Trajectory
    are **that turn's** per-turn result — turn-0's row included. Case totals (times, tool call counts) are kept per case
    only, so they go on turn-0's row alone. A result without per-turn results is one row of its top-level fields.
  - per-turn column matches are, as for single turns, live-only and not persisted. Only the **compared column-name
    pairs** (a gold column ↔ the pred column matched to it by value) persist, for single turns and per turn, so a
    reopened table still marks which columns were compared when only some gold columns were chosen. Value examples from
    column matching are customer data and are not kept.
- **Why**: follow-up turns need the same diagnostic density as turn-0 for multi-turn checking to work, and the per-turn
  cap keeps payload bounded.

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalRunService#updateResultById` · `TurnOutcome`
- **Tests**: `EvalRunServiceTurnResultsPersistenceTest`
<!-- /generated -->

#### TI-I33 · The references marked on an Eval Case's SQL are those of the SQL each side holds, plus substitutions
- **Applies to**: the table and column references and the pre-execution rewrite display on the gold and pred SQL of every turn
- **Rule**:
  - **what is marked**: table and column references (§7 references) are marked on **both gold and pred, per turn, from
    analyzing the SQL that side actually holds**. The server reads gold from storage; **pred is an execution product, not
    stored, so the client sends it in the request** — the analyzed SQL and the marked place cannot diverge. A case's
    gold, pred and follow-up turns are processed in one request by one analyzer, with no extra round trip; a per-SQL
    analysis failure only drops the marks there (as TI-I15). Display only: nothing persists, on demand as TI-I13.
  - **gold not yet saved**: while an Eval Case is being edited, its gold is not in storage yet, so **the client sends
    it in the same request** and the server reads it with the same analyzer and the same scope check as stored gold.
    This only tells the person, before saving, that the SQL cannot be read (with the same wording as the saved case);
    it never blocks the save and nothing persists.
  - **pre-execution rewrites** (SE-I46) are given as **one comment block at the SQL's tail**: the server appends
    `-- 실행 직전 변형:` and the items to the original, and **the agent receives that string**, as does the screen for every
    SQL but an Eval Case's turn-0 Gold SQL. That Gold SQL stays exactly as authored (below) and shows its rewrites as
    **one chip row under the editor** — a kind label and `from → to` per item, headed by the Eval Run they come from,
    on the authored layer only. The substituted spot (`from`) is tinted in the editor to pair it with its chip.
    Injection (RLS) has no spot to mark and exists only in the block or the chip row. Whether `from` exists is the only
    display rule.
  - **an Eval Case offers two layers of the same SQL**: *authored* (as registered) and *executed* (read-only). The person
    chooses authored, executed or both (authored by default), and the choice applies to gold and pred
    **together and for every turn**, so both sides are always read at the same layer. *Executed* is the
    statement after name resolution and date substitution, **before access shaping**: it runs as-is in a DB
    tool (the tool shapes it again when it runs). It is persisted per result and per turn (`gold_unshaped_sql` /
    `pred_unshaped_sql`), because the authored text plus the rewrite list cannot rebuild it (Semantic Layer expansion has
    no anchor). It is empty — with its reason stated, never silently
    absent — when the statement never ran (pred compile failure), when gold ran as split fragments or pred ended in a
    federation assembly (no single statement exists: the assembly reads the run's loaded results), and on runs recorded
    before this existed. The list rows keep the authored layer only.
  - the comment attaches **on single and multi-turn, on the immediate response and on persisted re-reads**. Persisted
    are the original plus the list (SE-I46); the annotated text is derived on read.
  - **the authored layer shows gold as registered**: the case definition, kept when results arrive — never the run's
    date-filled text or its tail comment. What the run changed is read in the chip row, at the marked spots and in the
    executed layer. It is not formatted (reformatting would crush the operator's line breaks); pred, machine output, is
    formatted.
  - RLS is not shown as a diff against the original; shaping's injections are received directly (`access_shaping.md` §4).
  - **a substitution's values are told in one place per SQL**, one value each: the tail comment block, or on an Eval
    Case's turn-0 Gold SQL the chip row — never both, and never in a further display. The mark in the editor only says
    where the spot is. **A mark says
    what it names**: a physical table or a physical column (`Physical Table` / `Physical Column`, as `ui_glossary.md`
    spells them) or a substituted spot — never a bare table or column, which could mean either side.
  - **RLS is not marked.**
- **Why**: references are a **SQL parsing product** (the tables and columns a SQL references), not Semantic Layer
  catalog membership, so nothing makes them gold-only; pred being unmarked was an omission, not a principle, and
  marking one side of a side-by-side comparison first raises "why only this side". Marking follow-up gold with turn-0's
  references is wrong for the same reason. One server-rendered string lets "what the agent got"
  be compared with what other SQL on the screen shows; two consumers drawing the same data separately diverge in format.
  On an Eval Case's Gold SQL the added lines inside the editor read as part of the SQL and hid what was added, so there
  the same list is drawn beside the editor instead, and the editor holds only what the author wrote. Per-line and
  in-place comments were tried and dropped: aligning clauses needs client-side SQL parsing (a WHERE scanner) that
  duplicates server rendering; people read a tail block well enough and agents read everything at once. Multi-turn
  screens use per-turn results, so passing them through raw would show an injection on single turns only, and one of
  the two assembly paths missing the comment would lose it on refresh; overwriting the stored text with the annotated one
  would double the comment on re-read. The authored layer keeps the registered gold because it says what the person
  saved: a date filled in where they wrote `{{today}}`, or a comment line they never wrote, reads as if saving had frozen
  the token, while the executed layer already holds the statement the run used; the chip row then points at the spot
  that changed. Rewrites are told as a comment, not as a diff against the original: (1) the tail comment is one server
  render that the agent and the other screens share, while a diff exists only on screen; (2) as a comment, the result is **still
  valid SQL** (copy and run). A diff is not clean either: with an existing `WHERE`, parentheses at both ends of the
  condition make that line "changed", not "added". Marks say `physical table`, not `semantic table` or a bare `table`, because these marks name physical
  tables the SQL references, judged by the parser, not the Semantic Layer catalog; `semantic table` would read as
  "registered in the Semantic Layer", and a bare `table` leaves the reader to guess the side. Values stay minimal for TI-I13's reason: substituted values annotate a subset of the SQL, so a
  second display beside the block or the chip row would hold the same information in two places. Offering both the authored and the executed SQL holds
  for the Eval Case view only, though more copies of SQL still do not tell what a code value like `'004528'` stands
  for: operators paste these statements into a DB tool to check them, and an authored statement in Semantic Layer
  vocabulary does not run there. The default of one layer at a time keeps one copy of each SQL on view; the
  substitution spots stay in the authored layer's marks.
  The shaped statement is deliberately not the executed layer: access shaping's injections are not on any answer
  surface (`access_shaping.md`), and a shaped statement pasted into a DB tool is shaped twice (ADR 0123). RLS appends a condition absent from the original, so
  there is no anchor to mark, and a mark for something absent leaves the reader unsure what they see. The same RLS rule
  applies to gold and pred (AS-I10), so comparison reading is unaffected; when RLS itself is suspected, that is a matter
  of reading the executed statement.

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalCaseReferenceService` · `SqlRewriteAnnotator`
- **Tests**: `EvalCaseReferenceServiceTest` · `SqlRewriteAnnotatorTest`
<!-- /generated -->

#### TI-I34 · A turn's gold is a set of combinable eval axes, including the outcome-kind axis
- **Applies to**: judging one turn
- **Rule**:
  - not a single result-set comparison but **a set of axis assertions**. Every turn has the **outcome-kind axis** (the
    two declarable kinds of §10.2; undeclared = SQL) and the **Trajectory axis** (§12; inactive without a declaration);
    only SQL-expecting turns also take the **Result axis** (result-set equivalence, SE-I1–SE-I5) and the Time axis.
    Verdict = the actual kind matches the declaration ∧ the other applicable axes.
  - case results keep turn × axis attribution.
- **Why**: multi-turn eval must check not only outcome (result equivalence) but structure (did the conversation give
  the right kind of reaction). Both combine in one utterance, and the kind axis keeps a structural pass from hiding an
  outcome failure. A new checking dimension extends by adding one axis, not by changing gold's structure.

<!-- generated: spec-links — do not edit -->
- **Code**: `OutcomeType`
- **Tests**: none
<!-- /generated -->

#### TI-I86 · The answer sentence is in no verdict
- **Applies to**: every turn verdict in Eval
- **Rule**: no verdict reads the natural-language answer. Kind, Result, Time and Trajectory are all fixed by the data
  recipe, so the response text gives the same verdict whatever it says, present or absent. quvi-data writes no answer
  sentence, so that text is only a clarification's question, an error message, or agent text that ended without SQL;
  it is shown as reference only and carries no verdict. Answer-grading keys left in stored old cases and
  results are not read, and never make them unreadable.
- **Why**: the orchestrator writes the answer — one outside quvi-data — and what quvi-data gives them is a
  data-surface result. Eval runs outside the orchestrator, so grading answer sentences would lock sentences of
  the side that does not write the user's answer. With the recipe right, whoever writes the answer gets the same
  material (ADR nwb8mh, ivxzbl).

<!-- generated: spec-links — do not edit -->
- **Code**: `TurnOutcome`
- **Tests**: none
<!-- /generated -->

#### TI-I43 · Turn-0's expected kind is a per-case opt-in, with no global switch
- **Applies to**: a case's turn-0 declaration
- **If all**:
  - turn-0 declares a kind other than SQL (the only one: clarification)
- **Then**: save the declaration on the case row
- **Otherwise**: (undeclared, SQL declared, or an undeclarable stored name, TI-I31) save no declaration
- **Why**: a global toggle changes the whole suite's meaning the moment it is on, breaking run-to-run comparability.
  With the declaration as the switch, undeclared cases keep their meaning.

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalCrudService#serializeTurn0OutcomeType` · `EvalCrudService#validateEvalCase`
- **Tests**: `EvalCasePortabilityTest` · `EvalCrudServiceMultiTurnTest`
<!-- /generated -->

### 10.4 Intended asymmetries (multi-turn)

#### TI-A14 · Clarification turns do not take the Time axis
- **Applies to**: clarification turns
- **Rule**: the Time axis is taken by SQL turns only. The Trajectory axis is not affected (TI-A18).
- **Why**: "how fast" is nothing to compare for a clarification — there is no performance baseline against gold.

<!-- generated: spec-links — do not edit -->
- **Code**: `AxisEvaluator` · `EvalComparisonJudge#finalizeAxes` · `EvalComparisonService`
- **Tests**: none
<!-- /generated -->

### 10.5 Out of scope (multi-turn)

- Deriving gold from the previous turn's result (dynamic gold): gold stays deterministic.
- **Content matching** of clarifications and clause-level failure attribution: only an extension point of TI-I34's
  future axes, not implemented (avoiding a nondeterministic LLM judge; determinism first). Answer-sentence content is
  graded in no kind (TI-I86).

## 11. Ingestion & Export

> The decision narrative is [ADR 0053](../adr/0053-agent-test-case-sheet-roundtrip-format.md) (why positional
> extension is impossible, why three branches, why ambiguity is rejected).

### 11.1 Purpose / Why

Cases are made one by one on screen too, but in practice they **come and go as spreadsheets in bulk**: the business
side gathers questions and gold SQL in Excel, operators move cases between environments, and people download, edit and
re-upload. Whatever this channel cannot express that a case record can is lost **silently** (the file passes, the
upload succeeds, only the values are gone). This section fixes the channel's expressiveness and round-trip preservation.

The sheet is an **authoring and moving channel**, not a backup channel: what it must carry is not "every field of a
case" but "what the import format can express" (§11.5).

### 11.2 Vocabulary (import and export)

- **Import**: creating cases in bulk by uploading Excel (.xlsx/.xls), CSV or JSON.
- **Export**: downloading the case list under the list's current filter as a file of the same format.
- **Header mode**: reads row 0 as column **names** and maps by them; column order and count are free, and per-case values can be carried.
- **Position mode**: the old rule that drops row 0 and reads by column **position** — `col0` = question (turn-0),
  `col1` = goldSql (turn-0), and from `col2` on, pairs of (question, goldSql) as follow-up turns. The follow-up area is a
  **variable area** whose width differs per row.
- **Form batch values**: the four result-comparison options set with the upload and applied to every case in the
  file (`ignoreRowOrder`/`ignoreColumnOrder`/`allowExtraColumn`/`tolerance`).

### 11.3 Invariants (import and export)

#### TI-I36 · Export and import are symmetric
- **Applies to**: the sheet channel
- **Rule**: an exported file can be re-imported as it is, and what the import format can express, export expresses
  too. Both directions' column-name sets come from **one definition**. A case the sheet cannot carry (a turn-0 kind other
  than SQL declared, with or without gold SQL, TI-I40; an alternative gold stored without a reason, which a new
  registration would refuse, SE-I80) is left out of the export and the export says how many were left out —
  it is never exported in a form the import rejects or reads as a different case.
- **Why**: this channel's failure mode is **silent loss**, not rejection — the narrower side drops values while the
  file passes and the upload succeeds. Two definitions drift with only one growing, again and again.

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalCaseFileService#export` · `EvalCaseSheetFormat` · `EvalCaseSheetFormat#buildHeader`
- **Tests**: `EvalCaseFileEndpointsTest` · `EvalCaseSheetFormatTest`
<!-- /generated -->

#### TI-I36b · Format does not split expressiveness
- **Applies to**: the import and export formats
- **Rule**: four formats — Excel (.xlsx/.xls), CSV, JSON — all using **the same name set**. A JSON object is one header-
  mode row (field name = column name; the export name `inputQuestion` and the CSV header name `sql` are accepted with
  the same meaning), and an unknown name is rejected as a typo, as in a header. So a received file re-uploaded **in
  another format** yields the same cases.
- **Why**: JSON exists because many sites' document security (DRM) locks only Office documents and lets plain text
  through, blocking Excel outright. Formats differing in expressiveness would return as TI-I36's silent loss.

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalCaseFileService#importFile` · `EvalCaseSheetFormat#readJsonCase` · `EvalCaseSheets#read`
- **Tests**: `EvalCaseFileEndpointsTest` · `EvalCaseSheetFormatTest`
<!-- /generated -->

#### TI-I37 · Mode is decided in three branches; ambiguity is rejected
- **Applies to**: deciding how to read an imported file
- **Evaluation**: first matching row, top to bottom

| # | Condition | read | reject |
|---|---|---|---|
| 1 | row 0's first two columns are not `question`/`goldSql` | position mode | no |
| 2 | they are, **and** at least one other column is named, and every named one is a known name | header mode | no |
| 3 | they are, **and** no other column is named, or every named one is an unknown name | position mode | no |
| 4 | otherwise | — | yes, the whole import (known and unknown names are mixed) |

- **Why**: the old header was decoration dropped regardless of content, so field files use arbitrary names in later
  columns; a file like `question,goldSql,q1,g1` read in header mode would lose its follow-up turns, and so would the
  old two-column export `question,goldSql` with follow-up pairs typed into the unnamed columns after it. A mix is
  rightly a typo, and either mode would go quietly wrong: a column ignored whole, or an option column read as a
  follow-up question.

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalCaseSheetFormat#detectColumns` · `EvalCaseSheetFormat#isKnownColumn`
- **Tests**: `EvalCaseSheetFormatTest`
<!-- /generated -->

#### TI-I38 · Value priority is cell > form batch value > NULL
- **Applies to**: each scoring setting of one imported row — the four result-comparison options and the three
  performance thresholds, plus `toolLimits`. Whether `allowWiderRange` (TI-I61's eighth setting) is one of them:
  decide: yes, as cell > NULL like the thresholds / no, it is outside this rule
- **Evaluation**: first matching row, top to bottom

| # | Condition | save |
|---|---|---|
| 1 | the row's cell has a value | the cell value |
| 2 | the item is one of the four with a form batch value, **and** the form sets one | the form value |
| 3 | otherwise | empty cell, and no form field or the form says "follow global": NULL, resolved at run time to the global value (TI-I61) |

- **Why**: the form spares a column in the common case of a whole file with one setting, while the more specific
  declaration, the cell, must win. No step promotes NULL to a default: doing so would cut every imported case off from
  the global setting for good.

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalCaseSheetFormat#readRow` · `EvalCrudService#addEvalCases`
- **Tests**: `EvalCaseSheetFormatTest` · `EvalCrudServiceEvalSettingsInheritanceTest`
<!-- /generated -->

#### TI-I39 · Import always adds new cases
- **Applies to**: import
- **Rule**: the sheet carries no id or display_no. Import adds new cases and does not update existing ones —
  decide: always, with no exception / except the operator's overwrite choice of TI-I59, which rewrites the case with the
  same question. display_no is assigned append-only (TI-I18). Re-uploading an edited download leaves the original.
- **Why**: identifiers in the sheet would open a path to overwrite arbitrary rows from outside the screen, against
  §8's dense and append-only rules.

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalCaseFileService#importFile` · `EvalCrudService#addEvalCases`
- **Tests**: `EvalCrudServiceDuplicateRejectionTest`
<!-- /generated -->

#### TI-I40 · Turn columns follow §10 as they are
- **Applies to**: header mode's turn columns
- **Rule**: they follow §10's turn rules without restating them. Turn-0 has no kind column (the turn-0 declaration,
  TI-I43, is web-authoring only; sheet round-trip support is a separate decision). A follow-up turn's undeclared kind is
  SQL (TI-I31). Declarable kinds are §10.2's **two** (SQL, clarification); any other value — actual-only `ERROR` or an
  undeclarable kind name — rejects that row. gold SQL is required only for **SQL** turns; it is normally empty for
  clarification turns (§10.2).
- **Why**: an import channel that became a second definition of turn semantics would part from §10. Header mode closes
  position mode's gap: unable to express kinds, it could not author clarification turns.

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalCaseSheetFormat#buildFollowUpTurn` · `EvalCaseSheetFormat#readRow`
- **Tests**: `EvalCaseSheetFormatTest`
<!-- /generated -->

### 11.4 Intended asymmetries (import and export)

#### TI-A15 · Position mode stays low in expressiveness
- **Applies to**: position mode
- **Rule**: it cannot carry outcome kinds or per-case options, and it is not extended. Its only task is to read existing
  files **exactly** as before; header mode carries extended expressiveness.
- **Why**: extending it positionally is impossible (ADR 0053), and old files must not change meaning.

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalCaseSheetFormat#detectColumns` · `EvalCaseSheetFormat#readPositionalRow`
- **Tests**: `EvalCaseSheetFormatTest`
<!-- /generated -->

#### TI-A16 · Export emits only columns that have values
- **Applies to**: export
- **Rule**: besides the two required columns and the four result-comparison option columns, a column appears only when
  at least one case has its value. A multi-turn file whose turns all expect SQL drops its `outcomeTypeN` columns and has
  position-rule width. **JSON export goes one step further and omits empty fields per case.**
- **Why**: an absent field reads on import the same as an empty cell, so TI-I36 holds, and the reason to choose JSON
  (a person opens and edits it) is not buried in empty fields.

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalCaseFileService#writeJson` · `EvalCaseSheetFormat#buildHeader`
- **Tests**: `EvalCaseSheetFormatTest`
<!-- /generated -->

#### TI-A17 · The status filter is not reflected in export
- **Applies to**: export's filter
- **Rule**: search text, number and classification filters are reflected; the passed/failed/not-run filter is not.
- **Why**: it is a client-side display filter based on run results, which the server cannot reproduce from cases alone.

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalCaseSearchService#search`
- **Tests**: `EvalCaseSearchServiceTest`
<!-- /generated -->

### 11.5 Out of scope (import and export)

- **Full backup of case records**: the sheet is an authoring and moving channel. Preserving and restoring every field
  of a record is a DB-level backup's job, not to be imitated by a spreadsheet round trip.
- **Update (upsert) import**: excluded by TI-I39; a path that carries identifiers and overwrites existing rows is a
  separate decision.
- **Content matching of clarification turns**: as §10.5; the sheet carries only the expected *kind*.
- **Round trip of the expected Trajectory (§12)**: call sequences and argument expectations would be crammed as nested
  structure into one cell, with a high risk of round-trip loss. Web-authoring only (TI-A22).
- **Exporting run results**: cases (input) and run results (output) are separate channels; this section covers cases only.

## 12. Trajectory

> §12 locks what the agent called **with which arguments in which order** within one turn. The outcome kind (§10.2) is
> one value — *how it ended*; Trajectory is the sequence — *how it got there*. The two do not overlap and combine by
> AND (TI-I34).

### 12.1 Purpose / Why

Of the two declarable endings, only SQL has an oracle, the gold result set (§10.2). Clarification has no gold, and that
is also the side whose checking surface grows as tools grow; relying only on the oracle relies on the side that does not grow.

Even SQL, which has the oracle, says only pass or fail, not *why*. Failing without reaching the needed schema and
failing after reaching it and misusing it call for different remedies, yet the result alone cannot tell them apart.
Trajectory fills that gap — orthogonal to the oracle, not replacing it.

### 12.2 Vocabulary (Trajectory)

- **Expected Trajectory**: the ordered sequence of Expected Calls declared for one turn. Without a declaration the
  Trajectory axis is inactive.
- **Expected Call**: a (tool, argument expectation) pair.
- **Argument expectation**: the condition that call's arguments must satisfy.
- **Trajectory predicate**: a condition on the whole actual call sequence (call caps per tool or overall, and the like).
- **Prohibited Call**: a declaration that a given call must not happen.
- **Refusal observation**: a record that a prohibited call was attempted and blocked.

### 12.3 Invariants (Trajectory)

#### TI-I48 · The kind of (tool, argument), not the tool name, owns the judging method
- **Applies to**: judging an Expected Call's arguments
- **Rule**: a case may declare a sequence of Expected Calls for a turn, each a tool and an expectation on its arguments.
  **How an argument is matched is not the case's choice**: an argument that is executable SQL aimed at business data is
  judged **by execution** — equivalence with the result set of executing gold (`sql_eval.md`); any other argument by
  **predicate**. **Today the Trajectory axis judges arguments by predicate only**: execution-based judging is held by the
  Result axis and has not been absorbed into this form. Once absorbed, a SQL turn's gold SQL becomes **the argument
  expectation of a one-call expected Trajectory**, both special forms of one thing; the place to attach it is argument
  judging alone.
- **Also**: a predicate's table and column names match a semantic name and its physical alias (SL-I3) alike: the names
  are expanded through the manifest of the Version the case runs on before contains or forbidden is judged, so a call
  that wrote the physical name meets a contains on the semantic name and cannot slip past a forbidden one.
- **Why**: hanging the method on the tool *name* breaks in two places. First, more than one tool already takes
  executable SQL — names are split on purpose because each agent needs a different description — and more will
  split. Second, the same tool given a statement that calls a document function has no result-set equivalence: the case
  would break whenever the Document Index changes, so the fitting judgment there is a "what did it find" predicate. With the kind owning the
  method, the case language stays as tools grow, and each new tool needs only its judging method decided. The agent may
  write either name for one table, and a match on the name as written would fail a contains and pass a forbidden.

<!-- generated: spec-links — do not edit -->
- **Code**: `ArgumentExpectation` · `ExpectedCall` · `TrajectoryEvaluator#matchesArguments`
- **Tests**: `TrajectoryEvaluatorTest`
<!-- /generated -->

#### TI-I49 · Order is judged only as an order-preserving subsequence
- **Applies to**: order constraints between Expected Calls
- **Rule**: they pass when the declared order appears in that order within the actual call sequence; undeclared calls in
  between do not fail them. **An exact match with the whole actual sequence is not a criterion.**
- **Why**: exact matching of call structure collapses pass rates to single digits — in public benchmarks, while set
  metrics of *which* tools were called sit at 40–70%, exact matching of call *structure* is below 10% and near 0 for
  multi-turn. By that standard the whole suite turns red on every prompt or model touch, nobody uses it as a signal, and a
  suite not used as a signal is as good as none. A subsequence locks only what one really wants locked: what must come before what.

<!-- generated: spec-links — do not edit -->
- **Code**: `TrajectoryEvaluator#evaluateOrder`
- **Tests**: `TrajectoryEvaluatorTest`
<!-- /generated -->

#### TI-I50 · A Prohibited Call needs an explicit refusal observation
- **When**: judging a Prohibited Call ("do not call this tool with these arguments")
- **If all**:
  - a refusal or block of that call was observed
- **Then**: judge it passed
- **Otherwise**: judge it not passed, even when the call is absent from the Trajectory
- **Why**: absence cannot tell apart that the prohibition really worked and that the path was never touched so nothing
  could happen; only the first is checking, the second says nothing. This is a judging rule and also a demand on the
  runtime: a block that stops without recording cannot be checked.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpToolHandler#execute` · `ToolDispatcher#executeTool` · `TrajectoryEvaluator#evaluate`
- **Tests**: `TrajectoryEvaluatorTest`
<!-- /generated -->

#### TI-I51 · Results persist the Trajectory in a reconstructable form
- **Applies to**: run results
- **Rule**: they persist not only per-tool call *counts* but a form from which the **order and arguments** of calls can
  be reconstructed.
- **Why**: it is Trajectory judging's input, and parts the verdict does not read have value too — needless repeat calls,
  a Trajectory that had the right answer midway and lost it at the end, per-call cost; none shows in pass/fail.
  Parsing the execution record on demand instead of persisting would bind judging to the record's format and make
  finished runs impossible to examine later — the same reason TI-I24 keeps the workflow handle.

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalRunResultToolCallStep` · `EvalRunService#replaceToolCallSteps`
- **Tests**: `EvalRunPendingFinalizationTest` · `EvalRunServiceToolCallStepPersistenceTest`
<!-- /generated -->

#### TI-I52 · Tool limits do not depend on how the tool name is spelled
- **Applies to**: per-tool call limits a case declares
- **Rule**: they apply whatever spelling the model used to call the tool. Observed and declared names fold to the same
  canonical key at comparison time; neither stored value changes.
- **Why**: handler name matching is case-insensitive, so a differently cased tool **still runs normally**. Handlers do
  not accept former names, but a limit an operator declared earlier may still carry one, so the declared side folds
  them too. Exact string comparison would read executed calls as zero and pass the limit silently — what should fail
  shows green, and nobody notices.

<!-- generated: spec-links — do not edit -->
- **Code**: `AxisEvaluator#evaluateTrajectory` · `ToolName#canonicalKey` · `TrajectoryEvaluator`
- **Tests**: `AxisEvaluatorTest` · `TrajectoryEvaluatorTest`
<!-- /generated -->

#### TI-I53 · A refusal is a policy-blocked attempt, neither failure nor error
- **Applies to**: what counts as a refusal observation
- **Evaluation**: first matching row, top to bottom

| # | Condition | record |
|---|---|---|
| 1 | the model attempted the call **and** a system policy blocked it, so it did not execute | as a refusal, in the same sequence as executed calls, at the place it happened; it does not count toward call limits |
| 2 | an error after the tool executed (query failure, external server error) | not as a refusal |
| 3 | otherwise | not as a refusal (the call's form itself broke, such as argument parsing failure) |

- **Why**: one bin for all three would collapse the distinction TI-I50 sets up: a "prohibition worked" verdict would come
  true through an accident (parsing failure) or a normal-path error, and a pass would guarantee nothing. The place is
  kept because "what it tried, was blocked at, and switched to" is the Trajectory's value; it is outside limits because a
  limit measures work performed, not attempts.

<!-- generated: spec-links — do not edit -->
- **Code**: `ToolDispatcher#executeTool` · `ToolResponse#isRefusalCode`
- **Tests**: none
<!-- /generated -->

#### TI-I54 · Refusal records stay apart from prompt input
- **Applies to**: refused attempts
- **Rule**: they are not stacked in the execution history the model sees.
- **Why**: the execution history is input to prompts and audit; mixing blocked attempts in turns "what was executed"
  into "what was attempted" — changing the production prompt for the sake of the evaluation layer. The model already
  receives the refusal response in the conversation.

<!-- generated: spec-links — do not edit -->
- **Code**: `RefusedToolCall` · `ToolCallingAgentContext#addRefusedToolCall`
- **Tests**: none
<!-- /generated -->

### 12.4 Intended asymmetries (Trajectory)

#### TI-A18 · Every turn takes the Trajectory axis, whatever its kind — unlike the Time axis
- **Applies to**: which turns take the Trajectory axis
- **Rule**: all turns. Time takes SQL turns only (TI-A14).
- **Why**: Time means something only against a gold performance baseline; Trajectory is behavior, not performance, and
  needs no baseline. For kinds without gold, Trajectory is the only thing left to check.

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalComparisonJudge#evaluateTrajectoryAxis`
- **Tests**: none
<!-- /generated -->

#### TI-A19 · The same tool is judged differently by its argument
- **Applies to**: business data queries and document lookups
- **Rule**: they use the same execution tool, but only the former is judged by result-set equivalence (TI-I48).
- **Why**: one judgment per tool would break cases whenever the Document Index changes.

<!-- generated: spec-links — do not edit -->
- **Code**: `Nl2sqlResponse#lastSuccessfulDataItem` · `Nl2sqlSqlItem#isDocumentIndexItem`
- **Tests**: none
<!-- /generated -->

#### TI-A20 · Only the single-result detail carries arguments
- **Applies to**: the response paths that carry a Trajectory
- **Rule**: result lists and run details carry tool names and coordinates only; call arguments come
  only in a single result's detail.
- **Why**: the first two are payloads multiplied by the result count.
  Arguments are executed SQL text, so one call can be kilobytes; opening even one of them brings back the blow-up the
  list payload caps prevent.

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalRunService#getResultDetail` · `EvalRunService#readToolCallSteps`
- **Tests**: `EvalRunServiceToolCallStepPersistenceTest`
<!-- /generated -->

#### TI-A21 · Argument predicates are narrow on purpose
- **Applies to**: argument expectations
- **Rule**: today two predicates on a synonym set: contains and forbidden. The place to add more is argument judging alone.
- **Why**: predicates are added after seeing the real distribution of executed Trajectories; adding them without real
  data leaves predicates nobody uses and misses the needed ones.

<!-- generated: spec-links — do not edit -->
- **Code**: `ArgumentExpectation` · `TrajectoryEvaluator`
- **Tests**: `TrajectoryEvaluatorTest`
<!-- /generated -->

#### TI-A22 · The sheet does not express Trajectory declarations
- **Applies to**: expected Trajectories in import and export
- **Rule**: web-authoring only. Import adds new cases (TI-I39) and does not overwrite or delete an existing case's
  Trajectory declaration. When an operator's import overwrite (TI-I59) rewrites a case:
  decide: its expected Trajectory is cleared, as a field absent from the file / it is kept, since the sheet never touches Trajectory
- **Why**: a call sequence × argument predicate set would be crammed into one cell, causing massive ambiguity in the
  three-branch decision (TI-I37), and ambiguity is rejected by rule.

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalCaseSheetFormat` · `EvalCrudService#addEvalCases` · `EvalCrudService#updateEvalCase`
- **Tests**: none
<!-- /generated -->

#### TI-A24 · Expectations are table-less JSON; executed Trajectories have a persisted structure
- **Applies to**: storage of expected and executed Trajectories
- **Rule**: the expected Trajectory sits as JSON beside the follow-up turn declarations; the executed Trajectory has a
  persisted structure (TI-I51).
- **Why**: expectations are always read with their parent case and grow in shape as predicates are added (the ground of
  TI-I31); executed Trajectories are what axis judging and aggregation query. The storage forms split because the two
  sides' read needs differ.

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalCrudService#FIELD_TURN0_TRAJECTORY` · `EvalRunResultToolCallStep` · `FollowUpTurn`
- **Tests**: `EvalRunServiceToolCallStepPersistenceTest`
<!-- /generated -->

### 12.5 Out of scope (Trajectory)

- **Suite-level coverage**: "which declared path or tool never ran across the whole suite" is the suite's adequacy, not
  a case's pass or fail. One case cannot claim "this suite has such a case", so a case expectation cannot express it,
  and it is no judging axis either. This section stops at judging cases.
- **Persisting tool responses and reasoning**: what is kept as Trajectory stops at calls (tool, arguments); what the
  tool returned and what the model thought are not kept. They are not judging input and are by far the largest of the
  three. The raw execution record is cleaned after its retention period, so "it is in the trace" does not hold for
  arguments — which is why arguments are persisted separately.
- **Automatic cause attribution from the Trajectory**: diagnosing "at which step and why it failed" is analysis, not
  judging. Trajectory only persists that analysis's input; the agent-facing form of failure reports stays the operator
  tool's (§6).

## 14. Agent-driven runs (Eval)

> An agent outside quvi-data — one that reads the data surface's instructions, prompts and skills, the schema, and runs
> SQL over MCP — is what is measured. quvi-data does not answer; it hands out questions, judges each submitted SQL
> against Gold deterministically, records, and compares runs. The procedure the outside agent follows is the Eval skill.

### 14.1 Purpose / Why

The canonical way to answer a question is now an agent using the data surface, not quvi-data's own agent, so the thing
to measure is that agent. Running the cases is the client's job (it alone can give each question a fresh context);
judging and recording stay on the server, so the Gold never leaves, every client is judged alike, and the agent under
test never grades itself. Improving by measurement needs cases kept out of the improving loop (heldOut), a sense of how
much a score moves by itself (noise), and cost beside accuracy.

### 14.2 Invariants

#### TI-I96 · The `EditEval` operator tool runs no Eval Case; agent-driven runs exist where the deployment serves the MCP server
- **When**: a deployment starts
- **If all**:
  - the deployment serves the MCP server (`quvi.mcp-server.enabled`), which carries the Eval tools (MSF-EV1)
- **Then**: with the operator MCP tools (BOT, and the operator tools' half of the one door), open and submit (TI-C20, TI-C21)
  and the Eval skill are offered (MSF-EV1); a data connection may name a Branch to read on its URL (MSF-ID15);
  `ReadEval` reads by split (TI-C22) for every caller, the agent included
- **Otherwise**: none of this is offered and `ReadEval` reads without splits
- **Also**:
  - on every deployment and channel, `EditEval` runs no Eval Case. It takes op stop, op delete,
    op import and its setting areas; a call without an op, or with op run, starts nothing and is refused with a
    sentence that names the Eval skill and the open tool and points at `ReadEval` for results.
  - The agent cannot open a fresh context per case, so it never measures an Eval Case itself: it asks the person to run
    the Eval skill from an outside agent, and reads the results with `ReadEval`.
- **Why**: the agent worth measuring is the one that answers people through the data surface, and only a client can
  give each question a fresh context. A run answered by the agent's own model measured an agent that no longer answers people,
  and its heldOut details would leak through the reads. Running the tool needs no LLM now, so the surfaces keep it
  (MSF-I14).

<!-- generated: spec-links — do not edit -->
- **Code**: `ComponentFactory` · `EditEvalHandler#handle` · `McpEvalToolService`
- **Tests**: `ADataConnectionReadsTheBranchOnItsUrlTest` · `McpEvalToolsStandWithTheMcpServerTest` · `RunEvalRunsNoEvalCaseTest`
<!-- /generated -->

#### TI-I97 · An agent-driven run hands out questions only; Gold never leaves the server
- **Applies to**: every response of open, submit and `ReadEval` to an agent-driven run's driver
- **Rule**: open returns each case's number, question and split — never its Gold, alternative Golds, result
  comparison settings, expected outcome kind or Trajectory. Submit returns no Gold SQL and no Gold rows for any case.
  A reason that would repeat why the Gold failed to run is replaced by the sentence that the Gold did not run.
- **See**: TI-I98 · TI-C22
- **Why**: an agent that sees the Gold can answer by copying it, and a judge whose answer key travels to the examinee
  measures nothing.

<!-- generated: spec-links — do not edit -->
- **Code**: `AgentDrivenEvalRunService#start` · `McpEvalToolService`
- **Tests**: `EvalToolsHandOutNoGoldTest`
<!-- /generated -->

#### TI-I98 · A heldOut case's details never leave the server where Eval tools stand
- **Applies to**: every read of verdicts where TI-I96 holds, for every caller
- **Evaluation**: first matching row, top to bottom

| # | Condition | show |
|---|---|---|
| 1 | a train case | as before: verdict, reason, SQL, rows, workflowId |
| 2 | a heldOut case in submit's response | its verdict only |
| 3 | a heldOut case in `ReadEval`, a view of the Eval screens included (TI-C23) | only inside counts per verdict and successRate per split; never its number per verdict, question, Gold, SQL, reason, rows or workflowId |
| 4 | otherwise | as before |

- **Also**: the Eval screens read through `ReadEval`, so where Eval tools stand they show train cases only and say how many heldOut cases they left out.
- **Why**: details of a heldOut case become material for fitting that case, and a heldOut case fitted is a train case;
  only counts keep it a check of whether a fix generalises.

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalReadings#trainCases` · `McpEvalToolService` · `ReadEvalStatusHandler#withEvalSplits`
- **Tests**: `EvalScreenViewsTest` · `EvalToolsHandOutNoGoldTest` · `ReadEvalShowsHeldOutOnlyAsCountsTest`
<!-- /generated -->

#### TI-I99 · An Eval Case's split is the one a person set, else a stable draw from its case_key
- **Applies to**: the split of an Eval Case
- **Evaluation**: first matching row, top to bottom

| # | Condition | resolve |
|---|---|---|
| 1 | a person set train or heldOut | that split |
| 2 | otherwise | heldOut for one case in five, chosen by a fixed function of the case_key; train for the rest |

- **Also**: the draw writes nothing, so a case stays on the same side across Versions and runs, and empty is normal.
  The set value is an authored field of its Version: it follows fork, merge, diff, revert, Semantic Layer export and
  import and the sheet's `evalSplit` column (TI-I36), and is set by editing the case, by import or by applying a
  Suggestion. An agent-driven run keeps each case's split as it was when the run opened.
- **Why**: a heldOut set must exist without anyone curating it, and must not move with each run or Version — a case
  that drifts between sides leaks into training. A person still decides when the draw splits cases badly.

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalCaseVersionService` · `EvalSplit#of`
- **Tests**: `EvalSplitDrawIsStableTest`
<!-- /generated -->

#### TI-I100 · An agent-driven run takes one answer per case, from the person who opened it, while it runs
- **When**: an answer is submitted
- **Evaluation**: first matching row, top to bottom

| # | Condition | submit |
|---|---|---|
| 1 | the run is not an agent-driven run of the caller's Universe | reject |
| 2 | the caller is not the person who opened the run | reject |
| 3 | the run is not RUNNING | reject |
| 4 | the case is not one the run opened with | reject |
| 5 | the submitted SQL reads a load name it does not define (FED-I13.1) | reject, saying to write the answer as one Federation SQL |
| 6 | the case already has an answer in this run | reject |
| 7 | otherwise | save the answer as pending, judge it, then save its verdict; finalize the run COMPLETED when every case has a verdict |

- **Also**:
  - *Across instances*: claiming a case (rows 3 and 6 and saving it as pending) and finalizing the run each happen under
    the run's own row lock in a transaction of their own, so instances that receive answers at once still leave one
    answer per case, and exactly one of them finalizes the run. Judging happens outside the lock.
  - *An answer whose judging never ends* (its instance stopped mid-judgement) stays pending. The run then never has a
    verdict for every case, so no answer finalizes it; TI-I92 row 3 finalizes it as ERROR once no answer has been
    claimed for twice the per-case hard limit, and TI-I60 settles that pending row as Fail. A verdict saved after the run
    was finalized replaces that Fail and the run's counts are recounted, as a late answer does in TI-I60.
  - an empty or absent SQL is an answer — the case fails with the reason that no SQL was submitted. A run that
    receives no answer for twice the per-case hard limit is finalized as ERROR like any idle run (TI-I92 row 3); its
    unanswered cases are notJudged. No process runs an agent-driven run, so an instance's restart does not finalize
    it (TI-I92 row 1). A rejected submission saves nothing.
- **Why**: a second answer would let the driver retry a heldOut case until it passes, which turns heldOut into train;
  answers from another person would mix two agents into one measurement. A statement over loads cannot run where it is
  judged, whatever its result was: taking it as the answer would count a form error as a wrong answer, and rejecting it
  tells the driver nothing about the verdict.

<!-- generated: spec-links — do not edit -->
- **Code**: `AgentDrivenEvalRunService#submit` · `EvalRunRepository#lockForAnswer` · `EvalRunService#claimAnswer` · `EvalRunService#finishWhenEveryAnswerIsJudged` · `EvalRunService#updateResultById`
- **Tests**: `EvalAnswerClaimHoldsAcrossInstancesTest` · `EvalRunTakesOneAnswerPerCaseTest`
<!-- /generated -->

#### TI-I101 · A submitted SQL is judged against Gold through the same gate as Gold
- **When**: an answer is judged
- **Rule**: the submitted SQL and the case's Gold go through one execution path on the run's Version — name resolution,
  Access Rule shaping with the case's Eval Profile (else the caller's Request Attributes, TI-I85), the read-only check,
  Query Guard, the grading spill, reverse Code Mapping and the Masking decision — and the two results are compared as any
  result is (`sql_eval.md`), alternative Golds included. A submitted SQL that does not pass the gate fails with the
  gate's reason.
- **Why**: a comparison needs both sides in the same value space; a submitted SQL run on a looser path would be judged
  on rows its author could not have read, and a result without a Masking decision would be stored in the clear.

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalComparisonJudge#openSubmitted` · `EvalComparisonService#compareSubmittedSql`
- **Tests**: `SubmittedSqlIsJudgedThroughTheGoldsGateTest`
<!-- /generated -->

#### TI-I102 · An agent-driven run's conditions name the client that answered
- **Applies to**: the run conditions (TI-I58) of an agent-driven run, and the comparison of two runs' conditions
- **Rule**: the conditions record mode `agentDriven` and the client: its name and version as the MCP client introduced
  itself at `initialize` (or in the request on a session-less revision; absent when it did not), and the model and effort
  the driver declared. The server's own model is not recorded, since it answered nothing. Two runs' conditions differ
  when one is agent-driven and the other is not, or when the client's name, version, model or effort differ — besides
  the conditions TI-I58 already compares.
- **Why**: when two runs' success rates differ, a different client or model is the first thing that explains it. Two
  runs without a client compare as before.

<!-- generated: spec-links — do not edit -->
- **Code**: `AgentDrivenEvalRunService#start` · `EvalResultShape#conditionDiff` · `EvalRunService#readRunConditions` · `McpSession#setClientInfo`
- **Tests**: `RunComparisonPairsCasesByCaseKeyTest` · `RunConditionsNameTheClientTest`
<!-- /generated -->

#### TI-I103 · A difference within the noise is not an improvement
- **Applies to**: the comparison of a run with its previous run per split (TI-C22)
- **Rule**: the noise of a split is the population standard deviation, minimum and maximum of that split's success
  rate over the run's Version's latest completed runs — at most five, the run itself included when completed — whose
  conditions are the same as the run's (TI-I102) and whose case set is the same. withinNoise is true when the change in
  the split's success rate from the previous run is at most twice that standard deviation, false when it is more, and
  unknown (with a sentence saying to repeat the run under the same conditions) when fewer than two such runs exist.
  Runs without a client are measured the same way.
- **Why**: identical runs differ by themselves; reading that wobble as the effect of a change keeps changes that did
  nothing and reverts ones that helped.

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalReadings#noiseOf` · `EvalReadings#versus`
- **Tests**: `ADifferenceWithinTheNoiseIsNotAnImprovementTest`
<!-- /generated -->

### 14.3 Contracts

#### TI-C20 · open (`StartEvalRun`)
- **Applies to**: opening an agent-driven run
- **Rule**:
  - the run is on the caller's Universe's main Version as it is now, or on the open Branch the call names, as it is
    now. A Branch is named and resolved as a data connection's URL names it (MSF-ID15 rows 3 and 4): main named is main,
    and a Branch the caller cannot read, or that is not open, rejects the call before a run is made.
  - the cases are all of the run's Version's, or the chosen numbers, or one split. Numbers not on that Version come
    back as notFound; the call is rejected when no case remains.
  - a case that one submitted SQL cannot answer — it has follow-up turns, or its first turn expects a kind other than a
    data answer — is left out and listed with the reason.
  - a case naming an Eval Profile that does not exist rejects the call before a run is made (TI-I85).
  - the run records its conditions (TI-I58, TI-I102), the settings it ran with (TI-I89) and the cases it opened with,
    each with its split.
  - the response names the run's Version (its versionId and Branch name, main for main) and the data connection the
    answering agents must use: the data surface's address, with the Branch on its query for a Branch run, and a
    sentence saying so.
- **Why**: the run measures what the outside agent actually sees, so it is on the Version the agent's data connection
  reads, and the driver is told which connection that is. Leaving out cases a single answer cannot pass keeps the score
  a score of answers, not of the harness.

<!-- generated: spec-links — do not edit -->
- **Code**: `AgentDrivenEvalRunService#start` · `McpEvalCatalog` · `McpEvalToolService#connectionOf`
- **Tests**: `AnEvalRunOnABranchIsJudgedOnThatBranchTest` · `EvalRunsOnABranchCompareAlongTheVersionChainTest` · `EvalToolsHandOutNoGoldTest` · `StartEvalRunNamesTheConnectionToAnswerThroughTest`
<!-- /generated -->

#### TI-C21 · submit (`SubmitEvalAnswer`)
- **Applies to**: one answer of an agent-driven run
- **Rule**: judged by TI-I101 and saved like any result (TI-I21); the result has no workflow handle, since
  no Workflow ran. The driver may declare the answer's cost — input tokens, output tokens and elapsed time — which is
  recorded as declared: tokens on the result, the time as its time. A cost not declared is recorded as unknown, never as
  zero. The response carries the case's split, its verdict
  in ReadEval's words, the number of cases still unanswered, whether the run completed, and for a train case the reason
  and the submitted SQL's result preview (TI-I6), masked for the caller.
- **See**: TI-I97 · TI-I98 · TI-I100
- **Why**: the verdict lets the driver see progress; the train reason lets it learn; nothing else is needed to go on.

<!-- generated: spec-links — do not edit -->
- **Code**: `AgentDrivenEvalRunService#submit` · `EvalRunService#applyAxes` · `McpEvalToolService`
- **Tests**: `EvalToolsHandOutNoGoldTest`
<!-- /generated -->

#### TI-C22 · `ReadEval` by split
- **Applies to**: `ReadEval` where Eval tools stand (TI-I96)
- **Rule**:
  - view status adds counts and successRate per split, over every case of the population; case numbers per verdict,
    sources, questions and details cover train cases only, and asked heldOut numbers are named as not shown (TI-I98).
  - with a run coordinate it adds, for that run against its previous completed run (TI-I26), per split: regressed,
    improved, moved, notInPrevious and notJudgedNow — train as case numbers, heldOut as counts — the success rate change,
    the noise and withinNoise (TI-I103), with sameConditions and conditionDiff once for the run.
  - an agent-driven run's details carry each train case's declared tokens, and each split its summed tokens and time
    over the cases that declared them, with how many did — an undeclared cost is left out of a sum, not added as zero.
  - view runs adds each run's per-split total, passed and successRate.
- **Why**: the improving loop reads train failures and judges a change by both splits beyond the noise; everything it
  needs is here, and nothing about a heldOut case beyond its count.

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalReadings` · `ReadEvalRunsHandler#withEvalSplits` · `ReadEvalStatusHandler`
- **Tests**: `EvalResultShapeVersusTest` · `ReadEvalShowsHeldOutOnlyAsCountsTest`
<!-- /generated -->

#### TI-C23 · `ReadEval` views of the Eval screens
- **Applies to**: `ReadEval` views runPage, runSummary, runCases, runSettingsDiff, presetVerdict, runResults, cases,
  latestResults, result, caseHistory, classify, slReferences and reach
- **Rule**:
  - Each is one of the Eval screens' reads (Eval Cases, Eval Runs, one Eval Run, an Eval Case's page) and answers,
    as the response's body, what the screen's own request answers for the same person with the screen's defaults,
    refusals included: the two are one computation.
  - The Eval Case views (cases, latestResults, classify, slReferences, reach) read the Version the conversation is on.
    cases, latestResults, classify and slReferences may name another Version of the person's Universe, as an Eval Run's
    Eval Case opened on that run's Version does (TI-C11); that never moves the conversation. The Eval Run views take a
    Eval Run, Eval Case or result id; a Version they compare with or filter by is an argument, and one outside the
    person's Universe is refused by the request itself. No argument names the Universe.
  - Each is open to the roles the screen's request is open to: the Semantic Layer roles, Universe Admin, System Admin
    and Auditor, except classify and slReferences, which quvi-data takes by POST and so are not open to Auditor.
  - Result rows are masked in the Console group as every `ReadEval` read is (DM-O13).
  - A body over the response window comes cut, with where to continue, and the arguments stay the same for the next
    piece.
  - Where Eval tools stand (TI-I96), a heldOut Eval Case is in none of them (TI-I98): its rows are left out, the number
    left out is given as heldOutNotShown, asking for its result, history or references is refused, and presetVerdict
    gives its Eval Case numbers as not shown. In every view, a row or result whose Eval Case is gone, so that its split
    cannot be told, is treated as heldOut: left out and counted the same way, and refused in result. runSettingsDiff
    leaves out the change of an Eval Case that is heldOut in either of the two Versions compared or in the
    conversation's, and its summary counts only what is shown.
  - None runs, stops or changes anything; stopping an Eval Run is `EditEval`, and running Eval Cases is an Eval Run
    (TI-I96).
- **See**: TI-C11 · TI-C22 · TI-I98 · DM-O13
- **Why**: view status and view runs answer an agent: verdicts by case number, at most 50 cases' details, an Eval Case's
  history as run and status only, and the newest 200 Eval Runs without the worse and better counts. The screens list
  every Eval Case with its full settings, page through an Eval Run's results with their result tables, and pair an Eval
  Run with its base case by case; an agent tuning the Semantic Layer reads the same pairing to see which cases got
  worse, and the same settings difference to see what changed between two runs.

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalScreenView` · `ReadEvalHandler`
- **Tests**: `EvalScreenViewsTest`
<!-- /generated -->

#### TI-C24 · Test status and history are read without re-running
- **Applies to**: `ReadEval` views status and runs, read through the operator tools
- **Rule**:
  - two views stand together: each case's latest status (view status), and the list of past runs (view runs).
  - view status gives five verdicts (Pass, Grain, Range, Undecidable, Fail) with every case number per verdict;
    naming a run coordinate makes that one run the population (TI-C7). It also answers "what cases are there" and "how
    many cases about X": on request it carries every case's current question in the population, run or not.
  - one case's verdicts over time are view status's too: for the cases it is asked about (at most 10), it carries
    their status in the last 12 runs on the Branch's lineage, oldest first, and whether the case flips (TI-I83).
  - differences between runs other than the previous one are not computed here; the caller takes two runs' numbers and
    compares them (§9.3).
  - the operator tools run no Eval Case: to measure after an edit the agent asks the person to run an Eval Run from an
    outside agent (TI-I96) and reads the run here.
- **Why**: one view answers per-case questions, so a question about the list needs no separate op. The history is
  bounded to chosen cases because it grows with cases × runs; a flip is told by the same rule as the Eval screen's, or the
  agent and the screen would call one case wobble and regression.

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalResultShape` · `ReadEvalRunsHandler` · `ReadEvalStatusHandler` · `ReadEvalStatusHandler#putHistory`
- **Tests**: `GetTestStatusCarriesCaseHistoryTest` · `GetTestStatusCarriesCaseTextTest` · `GetTestStatusRunCoordinateTest` · `TestToolsKeepEveryVerdictTest`
<!-- /generated -->

### 14.4 Intended asymmetries

#### TI-A31 · An agent-driven run judges the Result axis only; Time and Trajectory are not judged
- **Applies to**: the axes of an agent-driven run's results
- **Rule**: Time and Trajectory are recorded as not measured and the case's overall verdict is its Result axis.
- **Why**: the server did not watch the outside agent: it saw neither its tool calls nor its time, and a declared time
  or call list is the examinee's own word. Cost is recorded as declared and compared, not judged.

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalComparisonService#compareSubmittedSql`
- **Tests**: `SubmittedSqlIsJudgedThroughTheGoldsGateTest`
<!-- /generated -->

#### TI-A32 · An agent-driven run reads the Version it names
- **Applies to**: the Version of an agent-driven run
- **Rule**: the run is on main unless the call that opens it names a Branch, whichever Branch the caller's operator
  connection stands on. Every answer is judged on the run's Version (TI-I101), so a run on a Branch grades answers with
  that Branch's Semantic Layer.
- **Why**: the outside agent answers through a data connection, which reads main unless its URL names a Branch
  (MSF-ID15); the run must be on the Version that connection reads, and the person names it once for both. The
  operator connection's Branch moves with the operator's work and would silently move the measurement.

<!-- generated: spec-links — do not edit -->
- **Code**: `AgentDrivenEvalRunService#start` · `McpEvalToolService#start`
- **Tests**: `AnEvalRunOnABranchIsJudgedOnThatBranchTest`
<!-- /generated -->

#### TI-A33 · The Eval skill goes to an outside agent only
- **Applies to**: who is offered the Eval skill
- **Rule**: the operator MCP tools offer it where TI-I96 holds — BOT, and the one door to a person who gets
  the operator tools; the data surface never does. The agent and Prospector inside quvi-data
  never load it.
- **Why**: the procedure needs a fresh context per question, which a client can give and an in-house node cannot; in
  the agent it would describe tools the agent does not have.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpCustomContext#resolve` · `ProductSkills#mcpOnly`
- **Tests**: `TheEvalSkillGoesToTheOutsideAgentOnlyTest`
<!-- /generated -->

#### TI-A104 · The former names of the Eval vocabulary are read and never written
- **Applies to**: what a person, a client or a stored record still carries from before the vocabulary became Eval:
  a tool or argument name, a Suggestion's stored tool, a setting key, a sheet or JSON key of an exported file, a stored
  value (text-store kind, Workflow entry type, Issue link type, Branch diff category), an address, a config key
- **Rule**: a former name is accepted wherever it can still arrive and is read as the current one; every name written
  from now on is the current one. A stored value of a former name is converted once at startup (DL-A2) when it can be
  moved, and read as the current one until then. An Audit Log line is never rewritten, so its former action and target
  names keep their kind and label.
- **Why**: a name held by a customer's file, a client's script or an append-only record cannot be rewritten by this
  product; refusing it would drop the Eval Cases, Tool Policies or links that carry it.

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalCaseSheetFormat` · `EvalStoredValuesMigration` · `FormerEvalConfigKeys` · `FormerEvalToolNames` · `FormerSettingKeys`
- **Tests**: `EvalCasePortabilityTest` · `EvalCaseSheetFormatTest` · `EvalStoredValuesMigrationTest` · `EvalToolNameMigrationTest` · `FormerEvalConfigKeysTest` · `FormerEvalNamesAreStillReadTest`
<!-- /generated -->

### 14.5 Out of scope

- **Running the questions**: how a client clears its context, spawns sub-agents or schedules cases is the client's.
  quvi-data has no engine for it.
- **An LLM judge**: verdicts are deterministic result comparison only (`sql_eval.md`).
- **Answers that need several SQL or a clarification**: such cases are left out of an agent-driven run (TI-C20), and
  no run measures them.
- **Merging what the loop kept**: the driver never merges; a Branch reaches main by a person (`sl_version.md`
  SV-I13).

## Appendix

### Open questions

- **TI-I38 — is `allowWiderRange` governed by the value priority?** TI-I61 counts eight scoring settings, but TI-I38
  names seven (four result-comparison and three thresholds). Option "yes": `allowWiderRange` follows cell > NULL like
  the thresholds, with no form value. Option "no": it is outside the rule. Today the import reads the cell, else NULL,
  with no form field, and export emits the column only when some case has a value.
- **TI-I39 — does import ever rewrite an existing case?** TI-I39 says import always adds and never updates; TI-I59 lets
  an operator's file import choose overwrite of the same-question case. Option "always adds": TI-I59's overwrite is an
  exception to be removed or reconciled. Option "except TI-I59": import adds, except that chosen overwrite. Today the
  code overwrites when the operator chooses it.
- **TI-A22 — does an import overwrite clear the expected Trajectory?** TI-I59's overwrite empties fields absent from the
  file, while TI-A22 and §11.5 say import never overwrites or deletes a Trajectory declaration. Option "cleared": the
  overwrite empties it like any absent field. Option "kept": the sheet never touches Trajectory. Today the overwrite goes
  through the edit path, which writes the absent turn-0 Trajectory as empty.
- **TI-I85 — the Eval Profile's Version**: a Profile lives in the Universe and is used on main's next run as soon as it
  is edited. The Eval Case's reference follows the Version, its values do not; whether to move them to Version values
  like the scoring defaults is decided by seeing use.
- **§7 classification — a canonical SQL signature primitive**: whether to extract §7's homogeneous cluster key as a
  separate canonical SQL signature primitive. An internal test-infrastructure decision; candidate homes are a new spec
  or an annex of `nl2sql_runtime.md`.
- **§7 classification — similarity by NL embedding (refining homogeneity)**: catching cases with the same meaning but
  different SQL (another function combination with the same result) needs an NL signal. Decided after weighing it
  against determinism and reproducibility.
- **§12 Trajectory — where suite-level coverage lives**: where "which path never ran", taken out of the judging axes by
  §12.5, is handled. It is suite adequacy, not case judging, so a separate section or a separate domain is the candidate.
- **§9.3 — the failure reason of items that ended in a clarification**: expecting SQL and getting a clarification is
  failure by contract (TI-I34), but the reason classification of the helper response assembly finds the result
  comparison, tool, time and exception axes all empty and falls back, so the reason becomes the two characters `"실패"`.
  A clarification signals not "metadata is wrong" but "the question is ambiguous", a different thing to fix, and that
  distinction does not reach consumers — the same response also goes out over MCP to external agents. The signal to carry
  is already in the result item (pending, and what is asked back); the reason
  classification just does not read it, so judging and execution paths are untouched. To decide: put it only in the
  reason string, or make the failure *kind* a structured field (which brings where to insert clarification in the
  existing ladder that orders failures by ease of debugging) · promote repeated
  clarifications to a case quality signal (which brings how to count clarification failures in scoring). **Out of
  scope**: reversing verdicts, grading whether a clarification asked the right question (the axis §10.5 explicitly defers), the session-driving path of cases expecting clarification.

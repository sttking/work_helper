# Masking — Business Intent

> ID prefix: DM
> Related: `semantic_layer.md` · `access_shaping.md` · `secret_at_rest.md` · `approval.md` · `../adr/0157-masking-is-decided-by-who-looks.md` · `../adr/rxyybj-masking-exceptions-per-admin-screen-group-and-role.md`

## 1. Purpose / Why

To answer, quvi-data takes in values such as resident numbers, account numbers and names. Customers'
security rules say these must not appear as they are on **screens people see** or in **persisted
records** (stored results, Trace, logs). The DB needs no masking view, function or grant: it returns
the original and quvi-data does all masking, since quvi-data does not change an on-premise customer's DB (AS-I1).

## 2. Vocabulary

### States

| State | Meaning |
|---|---|
| Hide from users | Masked for customers only, on screens; operators see the original. |
| Hide on screens | Masked for every person, on screens only. Persisted records keep the original, so operators see it in Trace; needs no at-rest key. |
| Hide from everyone | Masked for every person, with no original in persisted records. On screens it acts as Hide on screens; both include Hide from users. |
| touched | A turn's statement referenced a Hide from everyone column. |
| sealed for customers | The turn touched a column masked for customers. |
| encryption mark | Set on a turn whose rows were written encrypted. |

### Actions

| Action | Meaning |
|---|---|
| mask | Replace a value with its Masking Format. |
| mask all | Mask every column of a table; of a text, show nothing. |
| pass original | Give the original. |
| encrypt | Write with at-rest encryption; quvi-data can read the original back. |
| write masked | Write the masked value; no key restores it. |
| withhold | Send none of it out. |
| skip storing | Store a marker giving the reason instead of the body. |
| notify | Tell the reader columns are masked. |
| mark | Put `mask`·`maskPolicy` in a result column's metadata. |
| refuse | Decline the startup or save, stating why. |

### Other terms

- **Masking**: a setting per semantic column: **who** its value is hidden from and
  **how far**. Two answers (who: customer accounts only / every account, operators
  included; how far: screens only / records and logs too) amount to one of the three states.
  "customers only, records too" does not exist: masking a record hides it from operators' Trace as well.
- **Screen** (in this spec): an outbound place other than Trace: conversation answer, result table,
  progress display, table preview and SQL editor, reports, the Eval grading screen, MCP output.
  Trace reads persisted records for operator diagnosis, so Hide on screens does not apply there.
- **Masking Format**: the shape a masked value keeps: a listed method (`FULL` (all `***`, default) ·
  `HEAD_TAIL` · `LAST4` · `NAME` · `ACNO` · `CARD` · `PHONE`), or a rule the operator writes **by
  position** (keep the first/last n characters, mask n from the end/start) or **by regex** (find
  pattern → replacement steps). Whether separators such as hyphens and spaces are left out of the count,
  removed or counted is chosen apart from the method.
- **API masking policy name**: a free-text name per semantic column, carried in result column metadata (DM-I8).
  Independent of Masking.
- **operator**: a person holding the Universe Admin or System Admin role. **customer**:
  anyone else. Neither is the glossary's `Operator`, the person designated for runs no person triggered.
- **Outbound place**: any path by which rows or text reach a person: conversation answer, result
  table, chart, download, progress display, Eval grading screen, table preview and SQL editor
  (`chat_workspace.md`), reports, Trace, notifications (`notification.md` I9: masked with the verdict of the
  person who called them, as recipients have no account).
- **Persisted record**: what stays stored after the turn: result rows, answer text, the agent's
  execution state, Trace's LLM input/output and tool records, text logs.
- **lineage**: which physical column each result column came from.
- **verdict**: per statement, which result columns and which values in text to mask. The customer
  verdict is the operator verdict plus Hide from users columns.
- **column catalog**: the per-column Masking settings a verdict is computed from.
- **admin screen group**: the outbound places outside the chat workspace that show rows or text read from a
  SQL result, grouped by the set of roles that can open them (the groups: DM-O13).
- **Masking Exception**: a Universe's setting for one (admin screen group, role): pass original or mask, in
  place of what DM-O2 gives that role there.

## 3. Invariants

#### DM-I1 · Masking is not access control
- **Applies to**: what Masking promises
- **Rule**: only that the value does not appear as it is on screens and in records, not that the
  person cannot learn it. Specs and screen wording never mix the two.
- **Why**: the agent sees the original, so a value can resurface in answer text or chart labels, and
  masking text misses substrings and reformatting; narrowing `WHERE amount BETWEEN ...` reads a value
  never selected. That guarantee is an Access Rule column rule's.

<!-- generated: spec-links — do not edit -->
- **Code**: `MaskLevel` · `SensitiveMasker`
- **Tests**: none
<!-- /generated -->

#### DM-I2 · Records quvi-data reads back are encrypted; others are written masked
- **When**: a persisted record of a turn that touched a Hide from everyone column is written
- **If all**:
  - something inside quvi-data later reads its original (result rows, answer text, the agent's execution state)
- **Then**: encrypt
- **Otherwise**: write masked (Trace's LLM input/output and tool records, label samples given to the LLM)
- **Why**: the reader is quvi-data: resuming reads the execution state and Eval grading reads result
  rows in the original (compared masked, any answer passes). A record nobody reads back need not be reversible.

<!-- generated: spec-links — do not edit -->
- **Code**: `MaskedValueRegistry#holdsSensitive` · `MaskedValueRegistry#newBatchMasker` · `MaskedValueRegistry#recordStatement` · `Nl2sqlResultStorageService#saveItem` · `SensitiveMasker#touchesSensitive`
- **Tests**: `SqlAttemptsWrittenMaskedTest`
<!-- /generated -->

#### DM-I3 · The agent sees the original
- **Applies to**: tool results, the answer-writing LLM's input, the agent's execution state
- **Evaluation**: first matching row, top to bottom

| # | Condition | mask |
|---|---|---|
| 1 | a label sample (naming result columns) | yes |
| 2 | otherwise | no: pass original |

- **Why**: masked values break aggregation and interpretation. The exception needs no original, or an original
  carried in would be recorded again as this turn's LLM input.

<!-- generated: spec-links — do not edit -->
- **Code**: `MaskedValueRegistry#collect` · `MaskedValueRegistry#masksNothing`
- **Tests**: `SensitiveMaskerTest`
<!-- /generated -->

#### DM-I4 · Persisted records are handled when written
- **Applies to**: encrypt and write masked
- **Rule**: both happen at write time. Hide from users is outside this rule: records keep the original
  and only outbound places mask it, so it needs no at-rest key.
- **Why**: handled at read, the DB would hold the original for anyone reading the store (DBA, dump, backup).

<!-- generated: spec-links — do not edit -->
- **Code**: `MaskedValueRegistry#forUsers` · `Nl2sqlResultStorageService#finalizeTurn`
- **Tests**: none
<!-- /generated -->

#### DM-I5 · What cannot be traced is masked
- **When**: a result column's source is judged by lineage
- **If all**:
  - the statement references a column with Masking
  - the result column cannot be traced: a transformed expression (aggregate, `CASE`, string function)
    **or** any column of a statement with `UNION`, `INTERSECT`, `EXCEPT` **or** `MINUS`
    **or** an alias not in the lineage, even one named like a plaintext column
- **Then**: mask the whole column
- **Otherwise**: mask per lineage
- **Why**: a per-expression leak judge leaks silently the day it errs; an over-masked aggregate is
  noticed, a leaked resident number is not. A set operation takes headers from one branch, values from
  all. `SELECT *` headers are physical names, matched directly first, so it is not masked wholesale.
- **Also**: a `*` over a physical table references every column with Masking on that table, for this rule and
  for encrypt (DM-I2), though the statement names none of them.

<!-- generated: spec-links — do not edit -->
- **Code**: `SelectAliasTrace#extractForMasking` · `SensitiveMasker#newBatchMasker`
- **Tests**: `AssemblyMaskingFollowsExtractionTest` · `FederationSqlReportStatementTest` · `SensitiveMaskerDerivedExpressionTest`
<!-- /generated -->

#### DM-I6 · LLM bodies, questions and SQL text never reach the log
- **Applies to**: text logs at every level, for every LLM provider
- **Rule**: full prompts, responses and tool responses are never logged; only length, model and role. The same
  for a user's question as typed and for SQL text, which carries condition values (`WHERE name = 'Kim'`).
- **Why**: the text log is the one record neither encrypted nor masked; it is filed, rotated and
  collected, and the operator agent's log tools (`GetLog`, `GetAgentLog`) read it.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/llm/common/LlmBodyLog.java`
- **Tests**: `CodeMappingCollectionLogsNoDbRefusalTextTest` · `ColumnProfileCollectionLogsNoDbRefusalTextTest` · `DbRefusalTextNeverLoggedByHandlerTest` · `DocumentReadFailureLogsNoDbRefusalTextTest` · `EncryptionParseFailureLogsNoTokenTest` · `EvalCaseStoredJsonParseFailureLogsNoFragmentTest` · `ExecuteSqlLogsNoDbRefusalTextTest` · `FederationExtractionFailureLogsNoDbRefusalTextTest` · `GoldParseFailureLogsNoTokenTest` · `McpDataSurfaceLogsNoDbRefusalTextTest` · `NotificationConditionCheckLogsNoDbRefusalTextTest` · `OuterWithParseFailureLogsNoTokenTest` · `PromptAndToolBodyNeverLoggedTest` · `ProxyQueryFailureLogsNoErrorTextTest` · `QuestionAndSqlBodyNeverLoggedTest` · `ReportDatasetExecutionLogsNoDbRefusalTextTest` · `StatementParseFailureLogsNoTokenTest` · `TrialRunLogsNoDbRefusalTextTest` · `WatermarkProbeFailureLogsNoDbRefusalTextTest` · `WritePlanRequestLogsNoDbRefusalTextTest`
<!-- /generated -->

#### DM-I9 · A condition literal compared with a masked column is masked in what is kept
- **When**: a persisted record or text of a turn carries a statement (Trace's LLM input/output, tool history, answer text)
- **If all**:
  - the statement compares a string literal with a column that has Masking (`=`, `IN`, `LIKE`)
  - the copy is one nobody executes
- **Then**: write masked that literal, with the column's Masking Format; `LIKE` masks the pattern without its
  end wildcards
- **Otherwise**: pass original (the statement that runs, and the stored statement quvi-data re-runs)
- **Why**: masking only result values leaves the value the question was about in the statement. The agent
  and the re-run need the original (DM-I3), so only the copies nobody executes are masked.
- **Also**: pairing is by column name, as the catalog knows no table: a same-named plain column is masked
  too. Non-string literals and values the statement analysis cannot pair are not covered.

<!-- generated: spec-links — do not edit -->
- **Code**: `MaskedValueRegistry#collectLiterals` · `SensitiveMasker#literalValues`
- **Tests**: `ConditionLiteralMaskingTest`
<!-- /generated -->

#### DM-I7 · Hide from everyone needs the at-rest key
- **When**: the deployment has no at-rest key
- **Evaluation**: first matching row, top to bottom

| # | Condition | refuse |
|---|---|---|
| 1 | at startup, a re-runnable Version (main **or** a Branch in progress, a Branch with an open Pull Request) has a Hide from everyone column | startup; the notice says how to lower it in the DB, as screens are unreachable |
| 2 | an edit raises a column to Hide from everyone | the edit, as an error |
| 3 | a JSON import does so | that cell only, with a warning |
| 4 | Masking is offered as a choice | that option, with the reason |
| 5 | otherwise | no; lowering is never refused |

- **Why**: SEC-I7 stores plaintext and starts without a key; **only this rule reverses it**: the operator
  would believe in masking while rows and answers go to plaintext, and a warning log does not break
  that. Saves are refused first, or the next restart fails, a restart away from its cause.

<!-- generated: spec-links — do not edit -->
- **Code**: `SemanticColumnRepository#countSensitiveInLiveVersions` · `SemanticLayerService#updateColumn` · `SensitiveAtRestKeyGuard` · `SlExportImportService`
- **Tests**: `ClosedVersionsDoNotBringBackHideFromEveryoneTest` · `ColumnMaskingWaitsForAPressTest` · `MaskingNeedsAtRestKeyTest` · `SensitiveAtRestKeyGuardTest`
<!-- /generated -->

#### DM-I8 · A column with an API masking policy name is marked, and masked like any other
- **When**: a result column traces back to a semantic column with an API masking policy name
- **Evaluation**: first matching row, top to bottom

| # | Condition | mark |
|---|---|---|
| 1 | the column's value comes from policy columns with one policy name, processed or not (`NVL`, `SUBSTR`, `\|\|`, CASE `THEN`/`ELSE`) | `mask: "Y"`, `maskPolicy: <name>` |
| 2 | its value comes from policy columns with two or more names | `mask: "Y"`, `maskPolicy: <Fallback Policy Name>`, or the name first in the SQL when none is set |
| 3 | otherwise | no |

- **Also**: row 3 covers a column with no policy column, or one used only in a condition or `COUNT`.
  Every outbound place follows quvi-data's Masking regardless of the name: no caller gets a marked column as the
  original. quvi-data does not interpret the name. A column may have both a name and Masking. `mask: "Y"` never
  goes without a name. The judgment is apart from
  Masking's fail-closed (DM-I5): it follows where the value comes from, through function arguments and
  operators; a set operation merges the same position of every branch. A name is judged by table and
  column: a column of another table sharing the column name does not take it; when the table cannot be
  told, every name of the same-named columns counts. Names mix when columns of different policies are
  joined into one value, when branches of a set operation differ, or when the table is unknown.
- **Fallback Policy Name**: one free-text name per DB Source of a Universe; it is not Version data, so Branches do not touch it. It is read at every judgment, not
  carried in the manifest: the manifest cache is per instance, and a redundant deployment would keep
  the old name on instances that did not take the save. The run's DB Source decides; a statement with
  none (an assembly) takes the turn's default DB Source. Up to 200 bytes, as the policy name.
- **Why**: quvi-data is reached only through web_quvi and MCP (WI-I1, SS-C4), so there is no outside caller to hand a column
  to unmasked for its own policy; a column passed as the original would reach a person unmasked. The mark stays so a
  name an operator saved keeps its meaning. A processed value still carries the original's data, so it keeps the
  original's name.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: `MaskPolicyFallbackWriteTest`
<!-- /generated -->

#### DM-I10 · A value in text is masked as quvi-data wrote it
- **Applies to**: collecting the values of a masked result column to mask in text
- **Rule**: each value is collected both as the DB returned it and as the result page the agent reads writes it (a
  number in full digits, a date in its display form). Spellings the agent makes itself (a reworded number, a value
  with a particle) stay outside it (DM-I1, DM-A6).
- **Why**: the agent copies the page's spelling into its answer, and Trace keeps the page as LLM input. A DB's
  `3.5E+7` or `1990-05-17 00:00:00.0` appears in neither, so collecting only that spelling masked nothing there.

<!-- generated: spec-links — do not edit -->
- **Code**: `ResultPresentation#cellText` · `SensitiveMasker#collectCell`
- **Tests**: `MaskedValueAsThePageWritesItTest`
<!-- /generated -->

### Outbound places show values masked for the viewer's role

#### DM-O1 · Every outbound place, MCP included, shows only masked values
- **Applies to**: every outbound place
- **Rule**: every MCP surface is one: an outside agent is an exit to a person, not quvi-data's agent, and
  gets only masked values; no path exports the original (ADR m8qx2c). An agent that draws its answer from
  the data surface, quring-agent included, gets masked values too. Document text: DM-A2.
- **Why**: at-rest encryption is how the store holds a value; what a person sees is decided where it goes out.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpDataPlaneService` · `Nl2sqlResponse#forDisplay` · `ReportDatasetMasker#forAgent`
- **Tests**: `EvalFailureReasonCarriesNoMaskedValueTest` · `FederationSqlReportStatementTest` · `GetWorkflowTraceMasksBodiesTest` · `MaskedColumnErrorCarriesNoDbTextTest` · `MaskingCallSiteCoverageTest` · `ReportQueryCheckFailureWordingTest` · `RetrieveCodeMappingOutboundMaskingTest` · `StoredStatementMaskedColumnErrorTest` · `TraceBodyMaskValuesTest`
<!-- /generated -->

#### DM-O2 · Masking follows the role, not the screen
- **Applies to**: a value of a column with Masking
- **Evaluation**: first matching row, top to bottom

| # | Condition | mask |
|---|---|---|
| 1 | the caller is inside quvi-data (Eval, Gold grading) | nothing; it reads what the agent reads |
| 2 | the viewer is an operator | Hide from everyone and Hide on screens columns; in Trace, Hide from everyone only |
| 3 | the viewer is a customer | Hide from users, Hide on screens and Hide from everyone columns |
| 4 | otherwise | as row 3 (role unknown) |

- **Also**:
  - the two roles' verdicts are never merged into one.
  - on an admin screen group, a Masking Exception takes the place of rows 2–4 for the role it names (DM-O13).
- **Why**: customers reach some operator screens, so a split by screen leaks. Merged, Hide from users
  values would vanish from the Trace operators need.

<!-- generated: spec-links — do not edit -->
- **Code**: `MaskedValueRegistry#forUsers` · `MaskingViewer` · `Nl2sqlResponse#forDisplay`
- **Tests**: `MaskingCallSiteCoverageTest` · `ScreenMaskValuesTest` · `TraceMaskingViewerTest`
<!-- /generated -->

#### DM-O3 · Stored records are masked with their write-time verdict
- **When**: an outbound place reads a stored result **or** answer text
- **Evaluation**: first matching row, top to bottom

| # | Condition | mask |
|---|---|---|
| 1 | the verdict this viewer needs cannot be read | mask all |
| 2 | the viewer is a customer **and** the turn is sealed for customers | with the customer verdict |
| 3 | otherwise | with the operator verdict |

- **Why**: the verdict is stored with the record, as nothing at read time shows what ran or was seen.
  Row 2 never falls back to the operator verdict, which omits Hide from users.

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalRunService#displayMaskFor` · `Nl2sqlResultStorageService#displayPlanField` · `Nl2sqlResultStorageService#readDisplayAnswer` · `Nl2sqlResultStorageService#readMaskPlan`
- **Tests**: `EvalResultSealingTest`
<!-- /generated -->

#### DM-O4 · The encryption mark is set with the encrypted rows
- **When**: encrypted rows are written (writing an entry, the first spill batch)
- **Rule**: the encryption mark is set in the same write.
- **Why**: readers rely on it first (DM-O5, DM-O6).

<!-- generated: spec-links — do not edit -->
- **Code**: `Nl2sqlResultStorageService#appendStreamingRows` · `Nl2sqlResultStorageService#saveItem`
- **Tests**: none
<!-- /generated -->

#### DM-O5 · A marked answer with no masked copy reads as a restore failure
- **When**: an outbound place reads a turn's answer
- **If all**:
  - the turn has the encryption mark
  - no masked copy of the answer exists (an orphan turn finalized without its Masking record)
- **Then**: withhold the answer; show the restore-failure marker
- **Otherwise**: mask per DM-O3
- **Why**: the decrypted original must not go out.

<!-- generated: spec-links — do not edit -->
- **Code**: `Nl2sqlResultStorageService#readDisplayAnswer` · `SensitiveMasker#RESTORE_FAILED_MARKER`
- **Tests**: none
<!-- /generated -->

#### DM-O6 · The reader does not rely on the mark alone
- **Applies to**: each entry of a turn on its own (earlier ones may be plaintext); DM-O3 then applies
- **Evaluation**: first matching row, top to bottom

| # | Condition | mask |
|---|---|---|
| 1 | the turn has the encryption mark | as encrypted |
| 2 | the entry's first row is an at-rest envelope | as encrypted |
| 3 | the entry's first row cannot be checked | as encrypted |
| 4 | otherwise | as plaintext |

- **Why**: an orphan turn finalized before the mark is never rewritten; its decrypted original must not go out.

<!-- generated: spec-links — do not edit -->
- **Code**: `Nl2sqlResultRowStore#startsSealed` · `Nl2sqlResultStorageService#displayPlanField` · `Nl2sqlResultStorageService#isItemSealed`
- **Tests**: `FirstRowSealedProbeTest`
<!-- /generated -->

#### DM-O8 · Eval grading screen
- **Applies to**: the Eval grading screen
- **Rule**: Pass/Fail is decided on the original (DM-O2 row 1); the screen masks gold and pred tables,
  answers, mismatch reasons and per-turn results, the same while a case runs as when its result is
  reopened, except that a pass original exception (DM-O13) shows the original only on reopening. Without
  one, operators cannot see Hide from everyone values either, so a differing value there cannot be
  checked by eye.
- **Why**: the screen is an outbound place; grading is not.

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalComparisonJudge#markSensitive` · `EvalRunService#buildResultDtos` · `EvalRunService#displayMaskFor` · `MaskDisplay`
- **Tests**: `EvalFailureReasonCarriesNoMaskedValueTest` · `EvalResultSealingTest` · `FailReasonValueIsMaskedInWrittenFormTest`
<!-- /generated -->

#### DM-O9 · Table preview and SQL editor
- **Applies to**: preview, editor runs and downloads alike
- **Evaluation**: first matching row, top to bottom

| # | Condition | mask | withhold |
|---|---|---|---|
| 1 | the Masking settings cannot be read | — | all rows |
| 2 | the column is not registered in the Semantic Layer | no | no |
| 3 | the column is masked for the viewer (DM-O2) | its values | its value list |
| 4 | otherwise | no | no |

- **Also**: filters and sorts on a masked column are not blocked (DM-I1).
- **Why**: these screens show physical tables, whose unregistered columns cannot hold Masking. A value
  list is all of a column's values.

<!-- generated: spec-links — do not edit -->
- **Code**: `DbBrowseService#columnStats` · `DbBrowseService#editorMasker` · `DbBrowseService#maskCatalog` · `DbBrowseService#tableMasker`
- **Tests**: `DbBrowseCompletionCodesMaskingTest` · `DbBrowseMaskingTest` · `EditorSparesUnregisteredColumnsTest`
<!-- /generated -->

#### DM-O10 · Reports and Saved SQL run, then mask
- **Applies to**: re-running a report **or** Saved SQL
- **Rule**: the run is never blocked; its result is masked. A report's data is stored as the original
  and masked on the way out, since the agent's document editing reuses those rows.
- **Why**: the same statement runs masked in conversation. Blocking here would split one SQL by channel,
  and one Masking switched on would break every report on that column. Blocking is a column rule's job.

<!-- generated: spec-links — do not edit -->
- **Code**: `ReportDatasetMasker#forViewer` · `ReportDatasetRunner#run` · `ReportService#datasetPageFor`
- **Tests**: `ReportSnapshotMaskingTest`
<!-- /generated -->

#### DM-O11 · A report says when it masks
- **When**: a report is shown
- **If all**:
  - a column is masked for the viewer
- **Then**: notify
- **Otherwise**: nothing extra
- **Why**: an empty chart or a `***` table with no reason reads as a fault.

<!-- generated: spec-links — do not edit -->
- **Code**: `ReportDatasetMasker#masksAnything` · `ReportService#getDetailRendered`
- **Tests**: `ReportSnapshotMaskingTest`
<!-- /generated -->

#### DM-O12 · Trace's agent execution state
- **When**: Trace shows a turn's agent execution state
- **If all**:
  - the values the turn masked are known (stored encrypted at turn end)
- **Then**: mask the execution state with them
- **Otherwise**: withhold it
- **Why**: resuming reads it back in the original, so it cannot be masked when written (DM-I2).

<!-- generated: spec-links — do not edit -->
- **Code**: `TraceReadService` · `WorkflowTraceReader#nodeStateForDisplay`
- **Tests**: `NodeStateDisplayMaskingTest`
<!-- /generated -->

#### DM-O13 · A Universe sets Masking Exceptions per admin screen group and role
- **Applies to**: a value of a column with Masking, shown on an admin screen group to a person
- **Evaluation**: first matching row, top to bottom

| # | Condition | mask |
|---|---|---|
| 1 | the place is in no admin screen group (table preview and SQL editor, Saved SQL, reports, MCP data surface) | as DM-O2; no exception applies |
| 2 | none of the person's roles that open the group has a Masking Exception there | as DM-O2 |
| 3 | one of those roles has pass original **and** the record read holds the original | nothing |
| 4 | one of those roles has pass original **and** the record read holds no original (written masked, DM-I2) | as DM-O2 |
| 5 | otherwise | the column, with its Masking Format (every exception those roles have there is mask) |

- **Groups** (roles that open it: places):
  - **Console** — System Admin, Universe Admin, Semantic Layer Maintainer, Semantic Layer Approver, Semantic
    Layer Editor, Auditor: Eval grading screen; Trace's workflow result and agent execution state;
    Operator tools that run SQL or read Eval and Trace results, on every channel; an Issue's Question
    evidence table; Code Mapping values and search test; a new Eval Case Suggestion's Gold SQL run (SG-I15)
  - **Code Mapping collection** — Semantic Layer Maintainer: Code Mapping collection preview
- **Also**:
  - roles add up: a person sees the original when any of their roles that opens the group passes it (row 3).
  - a place belongs to the group of the roles that open it; when its gate changes, it moves group.
  - exceptions belong to the Universe, not a Version: a saved exception applies from the next read, on
    every Branch.
  - with no exception set, every place masks as DM-O2.
  - pass original reaches every Masking state, Hide from everyone included, wherever the record read
    holds the original (row 3).
  - only System Admin writes exceptions; curation readers read them.
  - Trace's session conversation shows the text as its asker was shown it and takes no exception.
  - what a place shows that is also written to a persisted record — an operator tool's result (the agent's
    conversation, or its client's on the MCP surface), a running Eval case (its progress
    record) — holds no original, so row 4 applies there: pass original gives DM-O2, mask still masks.
  - grading (DM-O2 row 1), the agent (DM-I3) and what is written to persisted records (DM-I4) do not change.
- **See**: DM-O2 (the role's default) · DM-O3 (which stored verdict a read uses) · DM-I1 (not access control)
- **Why**: who may see a value on an admin screen is a deployment's security call that differs by screen and
  role, while the column settings answer only "who" and "how far". Keying the exception by group **and**
  role keeps DM-O2's guard: customers reach admin screens too, so a screen alone would leak. One table per
  Universe, not per semantic column, because the answer is the same for every masked column.

<!-- generated: spec-links — do not edit -->
- **Code**: `AdminScreenGroup` · `MaskingExceptionService#resolve` · `MaskingGroupInterceptor` · `MaskingViewer#currentView`
- **Tests**: `CodeMappingCollectionPreviewMaskingTest` · `CodeMappingValuesTakeConsoleMaskingTest` · `EvalResultSealingTest` · `GoldSqlRunTakesConsoleMaskingTest` · `MaskingExceptionResolveTest` · `McpBotCallTakesMaskingExceptionTest` · `QuestionEvidenceTakesReaderMaskingTest` · `TraceNodeStatePassOriginalTest` · `UnreadableOriginalAnswerFallsBackToTheRoleDefaultTest`
<!-- /generated -->

#### DM-O14 · A Permit lifts the Masking over a person's own result rows
- **Applies to**: the rows of one result of a turn the person asked, read as a table page or a download
- **Evaluation**: first matching row, top to bottom

| # | Condition | mask |
|---|---|---|
| 1 | the person holds no Permit for Masking release over this result now (AP-I7) | as DM-O2 or DM-O13 |
| 2 | the person is not the one who asked the turn | as DM-O2 or DM-O13 |
| 3 | the rows cannot be read back from the store | as DM-O2 or DM-O13 |
| 4 | otherwise | Hide from users and Hide on screens columns pass original; Hide from everyone columns stay masked |

- **Also**:
  - the Permit reaches rows only: the answer's sentences, the conversation history, MCP output, notifications, Trace
    and what the agent reads keep their own verdicts (AP-I8).
  - a use of the Permit is recorded (AP-I9).
  - a Permit gives nothing a Masking Exception (DM-O13) already gives; where both apply, the wider reading holds.
- **See**: AP-I1..I9 (the Permit's frame) · DM-O2 · DM-O3 · DM-O13
- **Why**: people who may not see a value sometimes have a reason to, and the enterprise's own approval says so for
  one result and a while. Hide from everyone keeps its meaning (no original in persisted records is a promise to
  everyone), so a Permit never reaches it; and the Permit follows the one who asked, so it cannot become another
  person's way around their own Masking.

<!-- generated: spec-links — do not edit -->
- **Code**: `DefaultReleaseTargets#refusal` · `Nl2sqlResultRowsService#allRowsForAsker` · `Nl2sqlResultRowsService#pageForAsker` · `Nl2sqlResultStorageService#masksBeyondRecord` · `PermitService#holdsMaskingRelease`
- **Tests**: `PermitLiftsMaskingOverOwnRowsTest` · `PermitServesItsPersonAtTheirOwnReadingTest`
<!-- /generated -->

#### DM-O15 · A look at the screen carries text only when the viewer's screen is masked as the agent reads
- **When**: the person's browser answers `LookAtCanvas` (`chat_workspace.md` CW-I23) or `ControlCanvas` (CW-I25)
- **If all**:
  - the person viewing is an operator, or their role cannot be read
- **Then**: withhold every text and image of the look and pass positions, sizes and problem kinds only; notify the
  agent that the look was reduced. For `ControlCanvas` that is every name and value: the snapshot carries the `qid`,
  role, state and position of each element, and a step's refusal reason is one of a fixed list
- **Otherwise**: pass the look's text, cut short, and canvas images where the model takes images
- **Also**: quvi-data decides by the person's role when the answer arrives, never by what the browser says, and rebuilds
  the answer field by field: what it does not know is not passed.
- **See**: DM-O1 · DM-O2 · CW-C20
- **Why**: the agent that writes a report reads endpoint rows masked as for a customer, since anyone may open the
  document it writes (DM-O1). A customer's screen is masked at least as much, so its text gives the agent nothing new;
  an operator's screen shows Hide from users columns as the original (DM-O2 row 2), and its text or an image of it
  would hand the agent values it never receives otherwise (ADR [mj2rjt](../adr/mj2rjt-a-report-draws-with-an-in-house-kit-and-its-author-looks-at-the-screen-in-the-viewers-browser.md)).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

## 4. Contracts

#### DM-C1 · A turn is encrypted only if it touched a Hide from everyone column
- **When**: a turn's result store, history answer **or** Eval result is written
- **If all**:
  - the turn touched a Hide from everyone column (zero rows, or a use only in a condition, counts)
- **Then**: encrypt
- **Otherwise**: write plaintext
- **Why**: split criteria make one answer ciphertext here, plaintext there; one key for all history
  makes unrelated results unreadable when it is lost.

<!-- generated: spec-links — do not edit -->
- **Code**: `MaskedValueRegistry#holdsSensitive` · `MaskedValueRegistry#restore` · `Nl2sqlResultStorageService#finalizeTurn` · `SensitiveMasker#touchesSensitive`
- **Tests**: `SplitGoldTouchesStarColumnTest`
<!-- /generated -->

#### DM-C2 · Eval binds gold and pred into one verdict
- **When**: an Eval result is written
- **If any**:
  - gold touched a Hide from everyone column
  - pred touched one
  - in multi-turn, any turn touched one
- **Then**: encrypt the whole result
- **Otherwise**: write plaintext
- **Why**: the grading screen shows both tables side by side; handling one shows the value in the other.

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalComparisonJudge#markSensitive` · `EvalRunService#answerForStorage` · `EvalRunService#writeResultRows`
- **Tests**: `EvalResultSealingTest` · `SplitGoldTouchesStarColumnTest`
<!-- /generated -->

#### DM-C3 · A decryption failure fails one value
- **Applies to**: decrypting a stored value
- **Rule**: it is not an error; a deployment whose key changed keeps its screens and resumes working.
  The screen shows "복호화 불가".
- **Why**: an empty value would read as "no record".

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalRunService#openAnswer` · `Nl2sqlResultStorageService#deserializeRowOrEmpty` · `StoredValueCipher#open` · `WorkflowTraceReader#nodeState`
- **Tests**: `EvalUnreadableResultTest` · `Nl2sqlResultUnreadableRowTest` · `NodeStateDisplayMaskingTest`
<!-- /generated -->

#### DM-C7 · Too many values to mask in text drops the body
- **When**: text is masked by its values (DM-A5)
- **If all**:
  - more than 10,000 values are to be masked in text
- **Then**: skip storing the body
- **Otherwise**: mask
- **Why**: skipping the masking would leave the turn's records wholly original.

<!-- generated: spec-links — do not edit -->
- **Code**: `MaskedValueRegistry#redact` · `SensitiveMasker#MAX_REDACT_VALUES` · `SensitiveMasker#redact`
- **Tests**: `SensitiveMaskerTest`
<!-- /generated -->

## 5. Intended asymmetries / exceptions (false-positive guard)

#### DM-A1 · Trace masks results on read, LLM input/output on write
- **Applies to**: Trace
- **Rule**: results and execution state are masked on read; LLM input/output was masked on write.
- **Why**: the two branches of DM-I2.

<!-- generated: spec-links — do not edit -->
- **Code**: `Nl2sqlResultStorageService` · `WorkflowTraceReader#nodeStateForDisplay`
- **Tests**: `NodeStateDisplayMaskingTest`
<!-- /generated -->

#### DM-A2 · Document text read through the document functions is not masked
- **Applies to**: `DOCUMENT_SEARCH` and `DOCUMENT_READ` results, MCP included
- **Rule**:
  - documents skip the row/column permission axis and are read by the whole Universe (DOC-I6, DOC-A1). Because
    document text is not masked, a column a Document Query reads cannot carry Masking, and a column with Masking
    cannot be read by a Document Query: registering such a statement is rejected (DOC-C7), and so is turning
    Masking on for a column a Document Query on that Branch reads. A statement that cannot be parsed is not
    refused, and its document text is not masked either.
  - a document result column is never judged by its header name or by the words of the search: a result column
    named like a Masking column, or a Masking column's name in the search text, does not mask the result.
  - **plaintext credentials in prose**: `DOCUMENT_READ` returns them as they are. What stops them is the Document
    Query's registrant, who chooses what the statement reads.
  - **over MCP**: DM-O1's "only masked values" means Masking on Semantic Layer columns, not document text; this is
    DM-O1's exception.
- **Why**: nothing marks what to mask: Masking is per result column, not prose, and a Document enters outside the
  query surface, unlinked to Semantic Layer columns. Masking that cannot reach a value must not look as if it
  does, so the two are kept apart where they are set.

<!-- generated: spec-links — do not edit -->
- **Code**: `DocumentMaskingGuard#rejectIfAnyDocumentQueryReadsMaskedColumn` · `DocumentMaskingGuard#rejectIfReadByDocumentQuery` · `DocumentMaskingGuard#rejectIfReadsMaskedColumn` · `Nl2sqlResultStorageService#planJson` · `quvi-data/src/main/resources/seed/tools.yaml`
- **Tests**: `DocumentMaskingGuardTest` · `ImportDoesNotMaskAColumnADocumentQueryReadsTest` · `MergeDoesNotJoinADocumentQueryAndMaskingTest`
<!-- /generated -->

#### DM-A4 · Lineage over-masks
- **Applies to**: result columns judged by lineage
- **Rule**: `COUNT(ssn)` is masked though no value leaks (DM-I5), and a plaintext column of another
  table may be masked when it shares a masked column's name. When the same name carries different
  Masking Formats, it is masked in full.
- **Why**: lineage gives column names only, and DM-I5 masks what it cannot trace. A Masking Format is a
  free rule, so no side of a disagreement can be called the stronger, and letting the last one win shows
  a kept fragment of a value that another table masks in full.

<!-- generated: spec-links — do not edit -->
- **Code**: `SensitiveMasker#catalog`
- **Tests**: `SensitiveMaskerConflictingFormatTest` · `SensitiveMaskerDerivedExpressionTest`
<!-- /generated -->

#### DM-A5 · Values in text have a length floor
- **Applies to**: a value masked inside text
- **Evaluation**: first matching row, top to bottom

| # | Condition | mask |
|---|---|---|
| 1 | the value is one character | no |
| 2 | the value is digits only and shorter than four | no |
| 3 | otherwise | yes |

- **Also**: tables are masked regardless; short values may show in text (DM-I1).
- **Why**: masking `M` of `gender = 'M'` or `1` of `LIMIT 1` would mask unrelated characters everywhere.

<!-- generated: spec-links — do not edit -->
- **Code**: `SensitiveMasker#isRedactable`
- **Tests**: `SensitiveMaskerTest`
<!-- /generated -->

#### DM-A6 · Forms with particles attached are missed
- **Applies to**: values masked inside text
- **Rule**: matching is by whole word, so `홍길동님` and `홍길동이` are not masked.
- **Why**: without word boundaries part of an account number would match in unrelated digits.

<!-- generated: spec-links — do not edit -->
- **Code**: `SensitiveMasker#redact`
- **Tests**: `SensitiveMaskerTest`
<!-- /generated -->

#### DM-A7 · A partial Masking Format shows what it keeps
- **Applies to**: every Masking Format but `FULL`
- **Rule**: the kept fragment is visible; choose by "may it be seen", not readability.
- **Why**: that call is the operator's, so it is set per column.

<!-- generated: spec-links — do not edit -->
- **Code**: `MaskFormat` · `SensitiveMasker#maskValue`
- **Tests**: `SensitiveMaskerTest`
<!-- /generated -->

#### DM-A8 · A report's stored data keeps its query-time Masking and is not encrypted
- **Applies to**: a report's stored data
- **Rule**: it follows the Masking in force when queried; a settings change applies after a refresh,
  as with Access Rules. Unlike conversation results it is stored in plaintext, Hide from everyone
  columns included, masked only on screen.
- **Why**: the report keeps its rows as the original for reuse, with the query-time verdict (DM-O10).

<!-- generated: spec-links — do not edit -->
- **Code**: `ReportDataStorageService` · `ReportDatasetMasker`
- **Tests**: `ReportSnapshotMaskingTest`
<!-- /generated -->

#### DM-A9 · Records from before Masking was turned on stay as they are
- **Applies to**: persisted records
- **Rule**: Masking applies to what is written after it is turned on.
- **Why**: records are handled when written (DM-I4).

<!-- generated: spec-links — do not edit -->
- **Code**: `MaskedValueRegistry#holdsSensitive` · `Nl2sqlResultStorageService#readDisplayPlan`
- **Tests**: none
<!-- /generated -->

#### DM-A10 · A rule that masks nothing masks all
- **When**: a Masking Format rule is applied to a value
- **If any**:
  - the value is too short for the rule's positions
  - the regex does not match, or exceeds its time or depth budget
- **Then**: mask the whole value
- **Otherwise**: mask per the rule
- **Why**: as in DM-I5: an over-masked value is noticed, a value leaked because its shape differed is
  not. So a rule copied from a customer's function also masks the values that function left as they
  were (a one-character name, an account number of nine digits or fewer).

<!-- generated: spec-links — do not edit -->
- **Code**: `MaskFormat`
- **Tests**: none
<!-- /generated -->

## 6. Out of scope

- **Condition values inside SQL.** A literal such as `WHERE name = '홍길동'` stays in the stored SQL,
  Trace and a report's SQL text.
- **DB-side masking (views, functions, grants)** and gateway decryption: a decrypted result is masked like any other.
- **A guarantee that a value cannot be learned**: the Access Rule column rule's (DM-I1).
- **At-rest handling of secrets (credentials)**: `secret_at_rest.md`. This spec covers *result values* only.

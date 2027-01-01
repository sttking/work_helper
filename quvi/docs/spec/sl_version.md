# SL Version — Business Intent

> ID prefix: SV

## 1. Purpose / Why

The Semantic Layer is the set of semantic table, relation and mapping definitions used to turn a natural-language
query into SQL. These definitions change over time, and stability before and after a change, and the
ability to roll it back, matter to the business. **SL Version exists to treat the Semantic Layer like
Git**: keep the definitions in operation (main) apart from experimental changes (branch), verify a change's
effect before taking it into operation (merge), and return to an earlier point when a change proves wrong
(revert).

## 2. Vocabulary

### States

| State | Meaning |
|---|---|
| active main | The Universe's main now serving users; exactly one per Universe (SV-I3). "deployed" is a synonym, not a separate version axis (CM §6). |
| former main | A main commit superseded by a later one, kept as MERGED. |
| writable branch | A branch that is not main and is ACTIVE. The only version that accepts an edit (SV-I5). |
| frozen branch | A branch with an open Pull Request (SV-I10). |
| live branch | A writable or frozen branch. |
| closed branch | A branch ended by merge or close. Merge removes its definition data; close keeps it, so the branch can be reopened (SV-I26). Its row stays (SV-I4). |
| expired | The operator channel pointer passed its time limit and reads as main (SV-A13). |

### Actions

| Action | Meaning |
|---|---|
| fork | Create a branch by copying main's definitions into a new versionId. On the MCP forward surface a session's first write forks one with no name from the agent (SV-I27). |
| open | Create a branch from main under the name the agent gives it, and move the session onto it (SV-I27). |
| edit | Create, change or delete SL data in a version. |
| write | Change a branch's content through an edit op. |
| diff | List the change items between two versions. |
| advance | Make a new main commit; the previous main becomes a former main. Done by merge, partial merge, revert and startup alignment of standard values. |
| merge | Apply a branch's diff to main as a new main commit and close the branch, in one transaction. |
| partial merge | A merge of only a selection set and its dependent items. |
| close | End a branch without merging; a person or an Auto-close Rule does it (SV-I25). |
| reopen | Make a branch ended by close writable again (SV-I26). |
| rebase | Move a branch onto the current main by forward-applying its diff. |
| revert | Advance main to the content of an earlier main commit, leaving a commit that says so. |
| discard | Return chosen change items of a branch to its base; no commit (SV-C11). |
| snapshot | A read-only Version copied from a Branch when an Eval Run starts, so a later edit does not erase the state the run saw (TI-I89). Not a branch: it is in no branch list and cannot be edited, merged or opened as a PR. |
| open PR | Freeze a branch and fix a selection set for approval. |
| cancel PR | Unfreeze the branch and drop the selection set. |
| decline PR | A Semantic Layer Maintainer ends another's PR without merging, giving a reason (SV-C21). |
| approve | A person records an approval verdict on a PR. |
| request changes | A person records a change-request verdict on a PR. |
| delete | Remove a version row and what hangs on it. |
| reject | Refuse the request with an explicit error and write nothing. |
| abort | Stop a main advance already under way, write nothing, and do not retry. |
| intercept | When quvi-data refuses an operator screen's write as aimed at active main, the console asks for a new branch and sends the same write there (SV-C16). |
| align | Set the operator channel pointer to the branch the person now uses (SV-A12). |
| expire | Treat the operator channel pointer as unset, so readers see main (SV-A13). |

### Other terms

- **Semantic Layer** (hereafter **SL**): the semantic tables, relations, mappings and rules used to build SQL from
  a natural-language query.
- **Universe**: the scope the SL stands in and the isolation unit of SL Version. It wraps one or more
  sources; which statement runs on which source is owned by `universe.md`.
- **DB Source**: one registered physical data source. A Universe wraps it; it is not an isolation unit.
- **main**: the Universe's SL definitions in operation. **branch**: a working copy forked from main; many
  may exist at once, and each matters only while live.
- **version**: a point-in-time snapshot of SL definitions, a main commit or a branch. **versionId**: its
  unique identifier. **commit chain**: main's change history in time order.
- **base**: the version a branch was forked from, its merge base. A new main commit records the branch it
  came from the same way.
- **Auto-close Rule**: the rule an operator sets per Universe that closes branches nobody has written to for a
  number of days. With none set, nothing is closed (SV-I25).
- **conflict**: main changed after the fork, and the two changes collide (SV-C5).
- **change item**: the smallest unit of difference between two versions, identified by kind (semantic table,
  semantic column, expression, join, Access Rule, prompt, tool, response format, custom context, Eval Case,
  setting, wiring) and name.
- **Pull Request** (hereafter **PR**): the state in which a branch proposes all or part of its changes for
  main. It guarantees that what an approver reviewed and what is applied do not diverge: applying may
  shrink a proposal, never grow it (SV-C15).
- **selection set**: the change items a PR has fixed for applying to main.
- **proposer**: the person who created the branch, wrote to it, or opened the PR. A change an agent or MCP
  made sits on the branch under the person who asked for it.
- **fingerprint**: a fixed-length digest of a change item's identity (SV-I9).
- **wiring**: node wiring (which prompt, tool, response format and LLM override each node carries), plus
  the agent types of prompts, response formats and universe custom context, and the node custom
  context is loaded on.
- **settings**: the Effort Preset switch and default, agent settings, grading defaults and the refusal of statements
  outside the semantic schema (SV-I18).
- **product-owned row**: a context row holding the standard value (`context.md` term).
- **operator channel pointer**: the branch the operator tools currently point at for one (user, Universe), read by other
  surfaces (SV-A12).

## 3. Invariants

#### SV-I1 · All SL data belongs to a versionId
- **Applies to**: semantic tables, semantic columns, expressions, joins, Access Rules, prompts, tools, response formats,
  universe custom context, wiring, Code Mapping
  definitions and manual values, Eval Cases, and settings
- **Rule**: each row belongs to a specific versionId. Code Mapping's collected values and collection
  status are not on this list: they are observations, not authored, and versions share them (SV-A1, CM-I1).
- **See**: SV-I14 (Access Rule) · SV-I15 (editable fields) · SV-I16 (wiring) · SV-I17 (Eval Case) · SV-I18 (settings)
- **Why**: isolation per branch is the core value of SL Version, and data with no version context cannot
  say at which point in time it is true.

<!-- generated: spec-links — do not edit -->
- **Code**: `SlVersionCopyRegistry` · `SlVersionDataCopyService` · `SlVersionDeletionService#deleteVersion` · `VersionSettingService`
- **Tests**: none
<!-- /generated -->

#### SV-I14 · Access Rules ride the version axis, diffed per semantic table
- **Applies to**: Access Rules (row, column, physical address)
- **Rule**: like other SL data, they are never edited on active main; they are edited on a branch and
  reach main by merge. Rule rows have no natural key (N rows per semantic table) and are edited by full
  replace per semantic table, so they are **diffed as one snapshot per semantic table (physical table name)**,
  not per row, and merge **recopies all rules from the source version** instead of writing fields. Shaping
  semantics: `access_shaping.md`.
- **Why**: Access Rules decide who sees which rows, so we must answer what applied when (audit, rollback),
  and a weakened or deleted rule must show in merge review. Leaving them out of SV-I1's list loses them
  from both copy and diff.

<!-- generated: spec-links — do not edit -->
- **Code**: `SemanticAccessRuleService#saveConfig` · `SlVersionDiffApplyService#applyAccessRuleDiff` · `SlVersionDiffService`
- **Tests**: `AccessActiveMainEditGuardIntegrationTest` · `AccessVersionDiffMergeIntegrationTest`
<!-- /generated -->

#### SV-I15 · Every editable field of a versioned row rides diff and merge
- **Applies to**: every row that belongs to a version
- **Rule**: every field an operator can edit is carried by diff and merge. A value that is not to be on
  the row lives off the row entirely; nothing is half on.
- **Why**: a field editable on screen but missing from diff passes merge as "nothing changed", and the
  change silently vanishes when the branch closes; no failure, just no reaction. A semantic table's schema
  and database names were that half: merging a semantic table created or changed on a branch put only the
  source and table name on the new main, the runtime silently read the source's default schema, and a
  same-named table there answered with no error.

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalCaseVersionService#DIFF_FIELDS` · `RetrievalConfigService#set` · `SemanticTable#VERSIONED_FIELDS` · `SlVersionDataCopyService`
- **Tests**: `RetrievalAutoTunerApplyGateTest` · `SlTableSchemaVersionCarryTest`
<!-- /generated -->

#### SV-I16 · Wiring is a version value
- **Applies to**: wiring
- **Rule**:
  - one set per version lives in a storage place off the row: node wiring as per-version node rows,
    agent types and load nodes as per-version bundles keyed by name
  - both are copied by fork, appear in diff as wiring items (one node, or one kind and name), and are moved
    and removed together by merge, revert, discard and version delete
  - they are edited only on a branch, like other SL data
  - choosing a new prompt, response format or custom context in a PR brings that name's wiring item along
  - tools have no agent types; node wiring says which node uses a tool (ADR hnd7rh)
- **Why**: swapping tools or changing a prompt or LLM and running an Eval Run is the commonest
  experiment. With wiring off the version, that experiment is an operational change and has nowhere to
  run. Wiring once stayed off as "not body, so not an experiment target" (ADR 0141, 0156), which used being
  off as its own reason. A new item without its wiring tag would load on the wrong agent.

<!-- generated: spec-links — do not edit -->
- **Code**: `NodeConfigEditService` · `NodeConfigResolver` · `SlMergeCheckService` · `WiringVersioning`
- **Tests**: `AgentWiringOnVersionAxisTest`
<!-- /generated -->

#### SV-I17 · Eval Cases ride the version axis
- **Applies to**: Eval Cases
- **Rule**:
  - each version has its own copies. Writes (add, edit, delete, import, an applied Suggestion) are
    branch edits only; they are rejected on active main and on a frozen branch. An Eval Case reaches main only
    by an approved PR's merge (SV-I13)
  - diff treats one Eval Case as one change item named by its question, carrying its editable fields
    (question, gold, grading settings, tool caps). The display number is per version and is not
    carried
  - identity differs from the SL core: a copy gets a new row id per version, and the same Eval Case across
    versions is paired by a key fixed at creation. Runs of a merged branch stay on the branch, and their
    results point at the new main's row through that key. Identity, numbering and results: TI §8·§9
- **Why**: an SL change and the gold fix it needs must travel in one PR for the approver to see both. When
  Eval Cases were a Universe-wide pool, merge could only preview affected cases, and someone editing the
  pool after merge changed every version's ruler at once. Bank evaluations also require change history and
  approval records for Eval Cases, which PR approval gives (ADR c4tq8w).

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalCaseVersionService#applyDiff` · `EvalCaseVersionService#requireWritableVersion` · `EvalCaseVersionService#snapshotForDiff`
- **Tests**: `EvalCasesRideTheVersionAxisTest`
<!-- /generated -->

#### SV-I18 · The Effort Preset switch and default, agent settings, grading defaults and the refusal outside the semantic schema are version values
- **Applies to**: settings
- **Rule**:
  - the Effort Preset settings turn Effort Presets on and name the default one (PL-I15). Agent settings change
    each question's retrieval and prompt (expression and Table top-K, personal custom context on/off,
    console conversation context-overflow recovery count). The grading defaults fill grading fields a
    Eval Case leaves empty. The refusal decides whether a statement that references anything outside the
    semantic schema is refused (SL-I69); a version without the key refuses
  - a version holds only the keys it sets; an absent key is the product default
  - diff treats one setting key as one change item; clearing a key is a change
  - a query, Eval Run or retrieval simulation on a version reads that version's values
  - old values left in a scope setting move into every version of that scope at startup and are then
    cleared; a scope with no version gets them the moment its first main is created
  - the Universe's other settings are off the version (test batch size, result retention, customer-screen
    spot floors, deployment infrastructure): they do not change results, or
    they decide who uses what
- **Why**: with this layer off the version, changing the default Effort Preset changes every version's answers
  without approval, and editing a grading default changes every version's ruler at once. An Eval Run with a
  different K or grading rule would be an operational change (ADR 8fcw5t).

<!-- generated: spec-links — do not edit -->
- **Code**: `LegacyVersionAxisAdoption` · `QuviRuntimeConfigurationProvider` · `UniverseConfigService#assemble` · `VersionSettingService`
- **Tests**: `LegacyVersionAxisAdoptionTest` · `VersionSettingsOnVersionAxisTest`
<!-- /generated -->

#### SV-I2 · Version context is decided explicitly at call time
- **Applies to**: every operation that reads or writes SL data
- **Rule**: the version context is decided explicitly when the operation is called. No silent reading
  of null or "default". An SL read op of the operator tools is no exception: the session's target branch changes
  mid-session (the agent opens a branch, the MCP surface forks at its first write (SV-I27), or a person switches
  explicitly), so the version it reads is fixed **when the op is called**, not when the tool surface is assembled.
- **Why**: a silent fallback makes the context a caller ran under untraceable and causes production drift. A version
  fixed at assembly would make a read after a promotion or switch read the old branch — an empty response or old
  registrations — so the agent would try to fix what is not on the current branch, or fix without seeing its value.

<!-- generated: spec-links — do not edit -->
- **Code**: `ContextVersionResolver` · `EditingSemanticReadContext#versionId` · `GetTableSchemaHandler` · `ListTableHandler` · `NodeConfigResolver#resolve` · `QuviRuntimeConfigurationProvider` · `SemanticReadContext`
- **Tests**: `ContextVersionResolverHeadlessTest` · `SemanticLayerSharedReadToolTest`
<!-- /generated -->

#### SV-I3 · One active main per Universe
- **Applies to**: each Universe
- **Rule**: exactly one active main exists. When main advances, the previous main is kept as MERGED.
- **See**: SV-I19 (across instances) · SV-I7 (creation)
- **Why**: "the SL in operation now" must be single for users' results to be deterministic.

<!-- generated: spec-links — do not edit -->
- **Code**: `LayerVersion` · `LayerVersionRepository#retireActiveMain` · `SlBranchService#advanceMain` · `SlBranchService#createVersionForUniverse`
- **Tests**: `ActiveMainIsSingleTest` · `SlVersionManagementTest`
<!-- /generated -->

#### SV-I19 · Main advances serialize across instances
- **When**: a merge, partial merge or revert advances main, with several instances running
- **If all**:
  - the conditional update that takes the old main off ACTIVE affects zero rows (another advance landed)
- **Then**: abort
- **Otherwise**: advance
- **Also**: two advances not yet committed that take the same version number are caught by the uniqueness
  of (Universe, branch name, version number); the two mechanisms are a pair (ADR 0033, 0080 D3). Either way the
  loser gets the same message: another merge just landed, reload and try again.
- **Why**: conflict check, diff and three-way copy all ran against the old main, so a retry would put a
  result validated against a stale base onto the new main. A person must look at the new main and judge again.

<!-- generated: spec-links — do not edit -->
- **Code**: `LayerVersion` · `LayerVersionRepository#retireActiveMain` · `SlBranchService#advanceMain` · `SlMergeService#retireMainOrAbort`
- **Tests**: `SlMainRetirementConcurrencyTest`
<!-- /generated -->

#### SV-I20 · A live branch's merge base is never deleted
- **Applies to**: deleting a version, and merge, rebase or conflict check on a branch
- **Evaluation**: first matching row, top to bottom

| # | Condition | delete | merge | rebase |
|---|---|---|---|---|
| 1 | a live branch has this version as its base | no: reject | — | — |
| 2 | the branch's base is already deleted | — | no: reject | no: reject |
| 3 | otherwise | yes | yes | yes |

- **Also**: row 2 also rejects the conflict check; the way out is a new branch from the current main. A
  chain of former main commits and closed branches does not block delete.
- **Why**: substituting the current main as base hides what main took in meanwhile, silently turns off the
  conflict check, and lands a result validated against a stale base. Blocking on history would make it
  impossible ever to clean up.

<!-- generated: spec-links — do not edit -->
- **Code**: `SlMergeCheckService#resolveMergeBase` · `SlMergeService#rebaseBranch` · `SlVersionDeletionService#deleteVersion`
- **Tests**: `ForkBaseOfLiveBranchTest` · `RunSettingsSnapshotTest`
<!-- /generated -->

#### SV-I4 · A branch is short-lived, and a closed branch keeps its row
- **Applies to**: every branch
- **Rule**:
  - a live branch is always one user's work context (decide: one user at a time, an explicit switch hands
    it over / any number of accounts may write it concurrently). It ends by merge or close (by a person, or by an Auto-close Rule, SV-I25)
  - merge removes the branch's definition data but **not its row**: the closed row carries the PR record
    (proposer, verdicts, who merged), and the new main commit points at it. The row goes, with that record,
    when a person deletes it
- **See**: SV-A9 (sharing a branch across accounts) · SV-A10 (PR record) · SV-I26 (reopen)
- **Why**: a branch is an experiment and verification tool, not a lasting environment. The row stays for
  history, not an Audit Log search, answers who changed, approved and took in each main
  commit, as with GitHub's merged PRs.

<!-- generated: spec-links — do not edit -->
- **Code**: `SlBranchService#closeBranch` · `SlVersionDeletionService#retireMergedBranch` · `VersionWriteGuard#rejectIfNotWritable`
- **Tests**: `SlVersionManagementTest`
<!-- /generated -->

#### SV-I5 · A version's data is an immutable snapshot; only a writable branch accepts edit
- **Applies to**: any edit aimed at a versionId
- **If all**:
  - the version is not main
  - the version is ACTIVE
- **Then**: edit
- **Otherwise**: reject (active main, frozen branch, former main, closed branch, and any state added later)
- **Also**: while a versionId lives, its data is an immutable snapshot; change is a new main commit or a
  branch edit. The test is an allow-list: listing states to block would make each new state silently editable.
- **Why**: cache, diff and conflict checks are stable only if the versionId decides data identity. Former
  mains and closed branches are the base of history, revert and fork; an edit through their versionId would
  change an already recorded commit.

<!-- generated: spec-links — do not edit -->
- **Code**: `RetrievalAutoTuneJobManager#applyAutomatically` · `RetrievalAutoTuner#applyProposal` · `VersionWriteGuard#rejectIfNotWritable`
- **Tests**: `DocumentQueryWriteRechecksTheBranchTest` · `ImportWritesOnlyToAWritableBranchTest` · `SlPrFreezeTest` · `VersionWriteGuardStatusTableTest`
<!-- /generated -->

#### SV-I6 · Revert applies only to main's commit chain
- **Applies to**: revert
- **Rule**: revert means something only on main's commit chain; branch data is never reverted. Discard
  (SV-C11) is not revert: revert leaves a new "reverted" commit in the operational history, while discard
  returns a work copy that never reached operation to its base and leaves nothing to record.
- **Why**: revert recovers an operational point in time; a branch is a workspace, not operation. The same
  reason allows discard.

<!-- generated: spec-links — do not edit -->
- **Code**: `SlMergeService#discardBranchChanges` · `SlMergeService#revertMain` · `SlVersionController#revertMain`
- **Tests**: `BranchDiscardChangesTest` · `MainCommitsKeepTheVersionChainTest` · `SlVersionManagementTest`
<!-- /generated -->

#### SV-I7 · A Universe always has its active main
- **Applies to**: creating a Universe or a main
- **Rule**:
  - Universe creation performs source binding and active main creation in one transaction, in that order:
    the Universe must stand first for main to read its anchor
  - a main is created only in a Universe with no main; a request to create one where an active main exists
    is rejected. After that, main changes only by SV-I13
  - creating a DB Source plays no part: a DB Source not bound to a Universe just sits in the catalog, and a
    Universe is born only by assembly
- **Why**: the customer flow (a person reading data) assumes an active main. Separating the two lifecycles lets the customer
  flow quietly depend on other flows (e.g. lazy auto-create on first SL screen visit), causing production drift.

<!-- generated: spec-links — do not edit -->
- **Code**: `SlBranchService#createVersionForUniverse` · `UniverseCrudService#create`
- **Tests**: `ActiveMainIsSingleTest` · `ConnectionCreationDoesNotBirthUniverseTest` · `UniverseAssemblyTest`
<!-- /generated -->

#### SV-I8 · "Latest version" is not a business concept
- **Applies to**: every access to SL data
- **Rule**: access is scoped only by (a) an explicit versionId the caller knows and passes, or (b) the
  current active main. Using the row with the largest version number as a silent fallback violates this spec.
- **Why**: version numbers increase separately per (Universe, branch), so the maximum need not be active
  main. A busy branch owns the max row, and the fallback silently exposes that branch to other users'
  customer flow: a direct cause of production drift.

<!-- generated: spec-links — do not edit -->
- **Code**: `ContextVersionResolver#resolve` · `QuviRuntimeConfigurationProvider` · `SlVersionQueryService#findMainVersion`
- **Tests**: `ActiveMainIsSingleTest`
<!-- /generated -->

#### SV-I9 · Change-item identity is stored and passed as a fixed-length fingerprint
- **Applies to**: every place that stores or passes a change item's identity
- **Rule**:
  - use a fingerprint, not the item's raw text, and keep a truncated label beside it for people. The label
    is display only, never identity, and items are never matched by label
  - fingerprinting does not change matching meaning: different raw text gives different fingerprints and
    vice versa. Changing the identity comparison rule itself (whitespace normalization and the like) is a
    separate decision and never rides along
  - the two sites have opposite rules, and swapping them breaks both: where a **row's identity** is stored,
    the item's identity comparison rule runs **before** fingerprinting (two items equal after normalization
    are one row; skipping it splits the duplicates the storage constraint catches from those copy folds);
    where **PR selection is matched**, nothing is normalized (those two are separate items an operator can
    pick apart; folding them applies two when one was picked). The "different raw text" sentence binds the latter
  - changing the PR selection fingerprint rule invalidates every open PR's selection, so it must ship with a
    procedure that force-closes open PRs
- **See**: SV-A11 (dependency expansion uses raw text)
- **Why**: for some kinds identity is the body itself, such as an SQL fragment of unbounded length
  (`semantic_layer.md`), while storage width is always bounded. Raw storage leaves a boundary however wide the
  column, a kind prefix makes the body's width structurally too small, and multilingual data runs out by bytes,
  not characters. A fingerprint alone cannot be read in operation, hence the label.

<!-- generated: spec-links — do not edit -->
- **Code**: `PrSelectedEntry` · `PrSelectionMatcher#tokenOf` · `SlPullRequestService#openPullRequest`
- **Tests**: `PrSelectionFingerprintTest` · `PrSelectionTransitionCloseTest` · `SlPrLongExpressionTest`
<!-- /generated -->

#### SV-I10 · Opening a PR freezes the branch
- **Applies to**: a frozen branch
- **Rule**: it cannot be edited (including discard and rename). This bounds SV-I5's "change is a branch
  edit" in time: edits are possible only while no PR is open. Editing resumes only by cancel PR (SV-C14).
- **Why**: a PR's value is one guarantee, that what the approver reviewed is applied as is. Allowing edits
  would make items the selection set points at vanish or change.

<!-- generated: spec-links — do not edit -->
- **Code**: `SlBranchService#updateBranch` · `SlMergeService#discardBranchChanges` · `SlPullRequestService#cancelPullRequest` · `VersionWriteGuard#rejectIfNotWritable`
- **Tests**: `AnEditHoldsItsBranchAgainstAPullRequestTest` · `BranchDiscardChangesTest` · `SlBranchRenameTest` · `SlPrFreezeTest` · `VersionWriteGuardStatusTableTest`
<!-- /generated -->

#### SV-I11 · Every selected item must be found at merge
- **When**: a PR merges
- **If any**:
  - an item of the selection set is not found in the branch's diff at merge time
- **Then**: reject the merge
- **Otherwise**: merge
- **Why**: by SV-I10 this cannot happen in normal flow; its occurrence signals a broken freeze. Silently
  dropping it would report success with part of the choice missing, defeating partial merge.

<!-- generated: spec-links — do not edit -->
- **Code**: `PrSelectionMatcher#unmatchedLabels` · `SlMergeService#partialMerge` · `SlPullRequestService#mergePullRequest`
- **Tests**: `SlPrSelectionScopeTest`
<!-- /generated -->

#### SV-I12 · A change item's identity includes its source
- **Applies to**: change-item identity and label
- **Rule**: identity includes the source the item lives on: same-named tables on two sources are two items,
  neither hiding the other. The label shown to people does not include the source.
- **Why**: a Universe can hold several sources, and a semantic table's physical identity is (source, table name).
  Without the source one of two same-named items silently drops, not rejected but missing from diff and
  merge, and the operator learns after merge. The label stays unqualified for a separate reason: it is
  display only (SV-I9), but a consumer reads it as physical table and column names to rewrite gold SQL.

<!-- generated: spec-links — do not edit -->
- **Code**: `PrSelectionMatcher#contains` · `SlMergeCheckService#expandWithDependencies` · `SlVersionDiffService#diffVersions`
- **Tests**: `MultiSourceTableDiffIdentityTest`
<!-- /generated -->

#### SV-I13 · Main changes only through a PR
- **Applies to**: every change of active main
- **Evaluation**: first matching row, top to bottom

| # | Condition | advance |
|---|---|---|
| 1 | an installation flow fills an empty slot of main: the first import into a main with no semantic table, merging the whole branch it was imported into once the person has seen its diff; restoring standard context (prompt, tool, response format) missing from main (UNI-I13; that scope has no approver yet) | yes, without approval |
| 2 | an installation surface is called after its slot is filled | no: reject |
| 3 | a Semantic Layer Approver or Maintainer reverts main | yes |
| 4 | the proposer merges their own PR | yes, only for a Semantic Layer Maintainer, with no outstanding change request or decline (SV-I21) **and** SV-I22 holding |
| 5 | someone merges another's PR | yes, only with one approval from a Semantic Layer Approver or Maintainer, no outstanding change request or decline (SV-I21), **and** SV-I22 holding |
| 6 | startup aligns active main's product-owned context and its wiring to the standard values (CTX-I1, CTX-C1), also right after a revert, **or** moves wiring and version settings left in an old storage place onto the versions (SV-I16, SV-I18) | yes, as a system change without approval: alignment commits only when something differs (CTX-A8); the move writes in place, no commit |
| 7 | otherwise | no: reject |

- **Also**:
  - the required approval count is fixed at 1, not chosen per Universe. A proposer never approves their own PR
  - whether a second person is required is decided by the person's role (Approver or Maintainer), not a
    Universe setting; there is no switch
  - a Maintainer merges from the branch directly: the server opens a PR and merges it in one step, so history
    shows a PR titled with the branch name. If their own PR's requirements (owner approval, change requests)
    do not hold there, no PR is opened. This step is offered only to someone who can take it in at
    once; anyone else calling the branch merge surface is rejected and told to open a PR
  - the first import does not check what else its branch holds: while main has no semantic table, every change the
    branch carries goes in with the import. The person sees all of it in the diff before merging, and row 2 closes the
    path once main has a semantic table
  - an installation surface is callable by anyone with an assignment, so left open it would change a running
    scope's main without approval (row 2). Context restoration also writes to live branches but skips frozen
    ones and returns their names: an open PR is a freeze
- **See**: SV-I21 (verdict counting) · SV-I22 (Semantic Table Owner) · SV-I23 (ending without merge) · SV-C15 (PR merge) ·
  SL-I72 (no Unverified semantic table on main)
- **Why**: history without split roles has no audit value, and split roles without history cannot be traced,
  so both stand together. No switch, because one Universe with it off means "main changes only by approval"
  cannot be said per deployment; no System Admin bypass for the same reason. Maintainer is not a bypass but a role
  recording "this person's change has no second person", and the role grant is recorded. That one person's
  will must not change main is a condition of two or more people sharing responsibility, not a principle,
  so a design a single-admin deployment can never change is prohibition, not control (ADR a9l6pt, k3mw7q).
  Row 6 has no approver because no person's change is in it: product-owned rows are a contract released with code
  that no surface edits (CTX-I1), and the move only relocates values the scope already ran with.

<!-- generated: spec-links — do not edit -->
- **Code**: `SlReviewService#requireDirectlyMergeable` · `SlReviewService#requireMergeable` · `SlVersionController#revertMain` · `VersionWriteGuard#asInstallation`
- **Tests**: `FirstImportMergesWithoutApprovalTest` · `SetupOnlyBeforeFirstWriteTest` · `SetupRepairLeavesOpenPrTest` · `SlPrDeclineTest` · `SlReviewGateTest`
<!-- /generated -->

#### SV-I21 · Only each person's last verdict counts
- **Applies to**: approvals, change requests and declines on a PR
- **Rule**:
  - per person, only the last verdict counts
  - when a PR is opened again (after cancel PR, or after its proposer reopens a declined PR's branch), approvals
    from the earlier opening do not count: the selection set changed (SV-I10)
  - a change request, and a Maintainer's decline (SV-I23), outlive openings until their author leaves a new
    verdict; until then the PR opened again does not merge
  - one whose author can no longer leave a verdict on this PR — the account is deleted, they stand in another
    Universe, or they are neither a Semantic Layer Approver or Maintainer nor a Semantic Table Owner of a semantic
    table it changes — stops counting, and the PR's verdict list says why
  - only the PR's proposer may cancel it
- **Why**: if cancel or reopen cleared them, cancelling or reopening and opening again alone would lift an
  objection, a Maintainer's included. An objection nobody can lift would end the branch for good without anyone
  deciding it, so it lapses with its author's standing.

<!-- generated: spec-links — do not edit -->
- **Code**: `SlPullRequestService#cancelPullRequest` · `SlReviewService#requireProposerToCancel` · `SlReviewService#review` · `SlReviewService#standsAcrossOpenings`
- **Tests**: `SlPrDeclineTest` · `SlReviewGateTest`
<!-- /generated -->

#### SV-I23 · Only a Semantic Layer Maintainer ends another's PR without merging
- **Applies to**: ending an open PR other than by merge, and deleting a branch with an open PR
- **Rule**:
  - ending another's PR without merging is a Semantic Layer Maintainer's decline (SV-C21) alone. The proposer
    does not decline but cancels; an Approver approves or requests changes and cannot end a PR
  - a decline needs a reason. A declined PR is never merged. Its proposer may reopen its branch (SV-I26): it comes
    back writable as after a cancel (selection set and PR fields empty, verdict record kept), and is fixed and
    opened as a new PR. **The decline outlives openings like a change request** (SV-I21)
  - nobody deletes a branch with an open PR: the proposer cancels first, or a Maintainer declines first. A
    closed branch may be deleted (SV-I4)
- **See**: SV-I24 (the proposer reads the answer)
- **Why**: if delete stood in for decline, the PR would vanish with its verdicts and reason without the
  proposer knowing. Decline is not given to Approvers: where one approval takes a PR in, one approver could also
  end it for good, making ending lighter than taking in; a change request only blocks, so it stays theirs (ADR vn7zr0).

<!-- generated: spec-links — do not edit -->
- **Code**: `LayerVersionRepository#beginMergeIfPrOpen` · `SlReviewService#recordDecline` · `SlReviewService#requireProposerToCancel` · `SlVersionDeletionService#deleteVersion`
- **Tests**: `SlPrDeclineTest` · `SlPrFreezeTest`
<!-- /generated -->

#### SV-I24 · The proposer reads their PR's answers in the product
- **Applies to**: the PRs a person proposes
- **Rule**: the product has no notification that reaches a person, so **the proposer reads answers in the product**:
  they can see the open PRs they propose and the PRs a Maintainer declined, each with every person's last
  verdict (a change request with its comment; a decline with who declined and why). A declined PR drops out
  when its branch is deleted.
- **Why**: otherwise a change request or a decline reaches nobody. The console has no notification, and a channel
  outside the product, such as mail, does not stand in an air-gapped deployment (ADR vn7zr0).

<!-- generated: spec-links — do not edit -->
- **Code**: `SlReviewService#myPullRequests` · `SlVersionController#listMyPullRequests`
- **Tests**: `SlPrDeclineTest`
<!-- /generated -->

#### SV-I22 · The Semantic Table Owner requirement
- **Applies to**: each item a merge applies (SV-I13 rows 4–5)
- **Evaluation**: first matching row, top to bottom

| # | Condition | merge |
|---|---|---|
| 1 | a Join item whose semantic tables cannot be determined | no: reject |
| 2 | a semantic table, semantic column or Access Rule item | only with approval from one owner of its semantic table, if it has owners |
| 3 | a Join item | only with approval from one owner of each side's semantic table that has owners |
| 4 | otherwise | approver requirement only (items not tied to one semantic table, e.g. Expression) |

- **Also**: an owner who is the proposer already consents for that semantic table; the approver requirement stays. A
  partial merge measures this over applied items only, while approval count and change requests apply to the
  whole PR.
- **Why**: with the semantic tables unknown, the owner requirement cannot be measured, so the merge cannot stand.

<!-- generated: spec-links — do not edit -->
- **Code**: `SlReviewService#requireMergeable` · `SlReviewService#status` · `SlTableOwnerService`
- **Tests**: `SlJoinPrOwnerRequirementTest` · `SlReviewGateTest`
<!-- /generated -->

#### SV-I25 · A branch is closed automatically only under the Universe's Auto-close Rule
- **Applies to**: closing branches nobody closed by hand
- **Rule**:
  - automatic close happens only when the Universe has an Auto-close Rule. The rule is one thing, "close branches
    nobody has written to for N days"; in a Universe without one no branch is closed automatically. There is no
    default, and a rule that cannot be read counts as not set
  - **idleness is measured from the last write.** A branch's time is stamped after a write commits (a stamp within
    a few minutes of the last is skipped); a branch never stamped is measured from its creation. A rolled-back write
    does not move the time
  - **closing changes only the state.** Definition data stays; the rule never deletes. Only writable branches are
    closed: a frozen branch is not (SV-I10)
  - **idleness is measured again at the moment of closing.** A branch written to after it was picked is not closed,
    and two instances cannot close one branch twice
  - **Universe Admin or System Admin sets and removes the rule.** Setting and removing it, and each branch it closes, are
    recorded in Audit Log, with the rule as the actor of a close it made, so a close the setter never pressed is not
    theirs. Whether the rule is on, and its N, are visible to people who cannot set it: they must know when their
    branch will close
  - **the effect shows before saving.** Choosing N shows the branches a sweep with that N would close now; this
    preview uses the same condition as the close and changes nothing
  - **a closed branch carries when, by whom and why it closed**: the rule's N if the rule closed it, the person if a
    person did. Reopen clears it. Branches closed before this record existed carry none
- **Why**: closing automatically silently cuts off someone's work, and how many days count as idle differs by
  deployment; a default would become every deployment's judgment. A closing setting must not be one whose result is
  known only after saving (ADR kjwvux).

<!-- generated: spec-links — do not edit -->
- **Code**: `LayerVersion#close` · `LayerVersionRepository#closeIfIdle` · `SlBranchActivity#touch` · `SlBranchIdleService#preview` · `SlBranchIdleService#save` · `SlBranchIdleService#sweep` · `SlVersionController#getAutoCloseRule`
- **Tests**: `BranchAutoCloseSettingAreaTest` · `SemanticLayerEditStampsAfterValidationTest` · `SlBranchActivityTest` · `SlBranchIdleServiceTest` · `VersionWriteGuardStatusTableTest`
<!-- /generated -->

#### SV-I26 · A branch ended by close can be reopened
- **When**: a closed branch is reopened
- **If all**:
  - it ended by close; a merged branch and main are never reopened
  - the base it forked from still exists; without it, merge and rebase reject the branch (SV-I20), so reopening
    leaves no way to apply it
  - no live branch has the same name, spelled the same; one that differs only in case does not block it (SV-C3)
  - if it is a PR a Semantic Layer Maintainer declined (SV-C21), the actor is its proposer
- **Then**: reopen: the branch is writable again and its last-written time is now, so it does not close again at
  the next sweep. A declined PR's branch comes back as after a cancel: PR fields and selection set empty, verdict
  record kept, and the decline blocks the next PR's merge (SV-I21)
- **Otherwise**: reject
- **Also**: a closed branch is deleted the same way as a live one, with one confirmation. Deleting a closed
  branch is not made heavier: that work is already let go of, so there is no reason it should be harder to delete than
  a live branch.
- **Why**: closing automatically is safe only if what was closed can be revived; with the data kept but no way back,
  closing is in effect irreversible. If someone other than the proposer reopened a declined PR, someone other than
  the person who received the decline would decide whether to fix it.

<!-- generated: spec-links — do not edit -->
- **Code**: `LayerVersionRepository#reopenClosed` · `SlBranchService#reopenBranch` · `SlReviewService#requireProposerToReopen`
- **Tests**: `SlBranchIdleServiceTest` · `SlPrDeclineTest`
<!-- /generated -->

#### SV-I27 · The operator tools' edits write only to the session's branch, which the agent opens
- **Applies to**: an op a call to the operator tools carries out. An edit op is any edit of SL data on the version axis
  (SV-I1), and any op that raises a card a person confirms to write into the session's branch.
- **Rule**:
  - an edit op writes only to a branch: the one its session already has or, on the MCP forward surface, the one forked
    right before its first write (MSF-I2). A call that has no branch and cannot fork writes nothing on main: it is
    rejected, naming the op that opens a branch. An op that is not an edit op (it reads, runs tests, reads logs) opens,
    forks and writes nothing
  - the agent opens a branch with the open op, before its first edit. The name is the agent's, chosen for the work it
    is about to do, in lowercase words joined by hyphens; a name another live branch holds is rejected (the name rules
    of SV-C3) and the session stays on main
  - the open op on a session that already has a branch opens nothing and names that branch. Only a person moves a
    session to another branch (SV-I28)
  - the open op is offered with every set of operator tools that carries an edit op, whether or not the node wiring
    links it there: a protected main with no way to open a branch would leave such a node unable to write anything. It is
    offered only to a person who may create a branch on the version screen, judged as a linked op is (MSF-I15)
  - the open op may name an Issue the work resolves; if this person may link Issues, the Issue is linked to the new
    branch (ISS-C6), so the merge closes it (ISS-I6). Otherwise the branch still opens and the reply says why it was not
    linked
  - applying such a card on main is rejected. The agent works only inside its branch and never merges or closes it
    (SV-I28)
- **See**: SV-I2 · MSF-I2 · SV-I4
- **Why**: a branch the agent opens and names says what the work is, so people reviewing PRs can tell one person's
  work from another's; machine names (prefix, user, date, counter) did not. An agent that opened its branch knows where
  its edits went; when a surface forked silently, the agent did not, and answered where it had written from guesses.
  Opening at the first edit, not at turn start, keeps read-only conversations from creating branches nobody edited and
  from moving the operator channel pointer, and the eval screen that follows it, onto an empty branch. The MCP forward
  surface keeps the fork as well: an outside agent that does not open a branch still gets one at its first write, and a
  person moves its branch by the MCP prompt (MSF-I2). A silent main change affects the customer flow of other users of
  the same Universe (SV-I4 applied), and an LLM's merge judgment is too risky, so a person decides (ADR r6ad5s).

<!-- generated: spec-links — do not edit -->
- **Code**: `AgentState#branchRequired` · `BranchContextService#openForOperator` · `BranchWriteTools` · `ComponentFactory#forActor` · `CreateBranchHandler` · `EvalCaseVersionService#requireWritableCase` · `ToolDispatcher#executeTool`
- **Tests**: `APreviewRaisesNoBranchTest` · `BranchContextServiceTest` · `ComponentFactoryTest` · `CreateBranchHandlerTest` · `MainConversationForksOnFirstWriteTest` · `MainIsProtectedUntilTheAgentOpensABranchTest` · `McpSessionBranchPinTest`
<!-- /generated -->

#### SV-I28 · Closing and merging a branch is a person's explicit decision; the agent only raises the card for it
- **Applies to**: branch and PR lifecycle (switch, review, merge, close) on every channel, MCP included
- **Rule**: nothing merges or closes automatically after an edit. The operator tools open a branch from main for their
  session (SV-I27) and read PRs — their state, verdicts, blockers and changes.
  - approving or requesting changes on, declining and merging an open PR go out as confirmation cards (UX-I20). The
    call writes nothing; only a person's confirmation runs the act, as that person, on the version screen's own path,
    so who may do it and what blocks a merge are judged as on that screen. A card this person could not confirm now is
    not raised: the call is refused with the reason. The card carries what the screen shows before the act: approvals
    against the required count, and for a merge the conflicts with main, the Eval Cases whose Gold SQL cites a
    definition the merge deletes and the validation issues the branch brings (SL-C14). The comment of a verdict and the
    reason of a decline stay editable on the card, and a change request or decline left without one is not sent, as on
    the screen
  - asked whether a PR is ready, the agent reads it and answers; the verdict is a person's, and the agent raises a card
    only for the act the operator named
  - everything the version screen and its PR window read, the agent reads: also the PRs this person proposed (open and
    declined, with each review's verdict), the Issues linked to a branch and the ones its PR can be linked to, and one
    version as the SL file or the file of its prompts, tools and response formats. What a merge would meet before any
    card is read by a test op, which writes nothing and needs no person present: the validation issues the branch brings,
    the Eval Cases a partial selection would break (not open to Auditor, as the screen's request is not), and, on the
    Auto-close Rule, the branches a sweep with given idle days would close now
  - moving the session to an existing branch, opening and withdrawing a PR, and merging, closing and reopening a branch
    outside a PR go out as confirmation cards too, each confirmed on the version screen's own path with the confirming
    person's roles (UX-I20); the screens stand beside them
  - on MCP, which draws no card, the person decides through the client (MSF-C8), and their answer runs the version
    screen's own path. The branch gap is filled by an MCP prompt (MSF-I9), not by a tool: prompts are a primitive a
    person invokes, so an outside agent cannot call them, and "a branch is a person's axis" holds
- **Also**: the branch lifecycle outside a PR decision (switch, open or withdraw a PR, close or reopen a branch) is the
  operator's, on the admin screens. The agent opens its session's branch, edits context inside it, reads PRs and raises
  the cards that approve, decline or merge one; it has no tool that does the rest by itself.
- **Why**: merge is high-stakes with production impact, too risky for an LLM to judge; a person reviews the change and
  decides (same grain as SV-I4). An approval the agent gave would fill SV-I13's second person with no person. A card is
  the person acting, not the agent (UX-I6): the agent prepares the act from the reading it does better (the diff, the
  blockers, the Issue it resolves), and leaving these acts on the screen alone made them ones the agent could not help
  with (ADR vp4swy). Running the screen's own path keeps one judgment of who may act. Moving a session to an existing
  branch writes into someone else's work, so it is a card the person confirms, never the agent's own move. Reading a PR
  changes nothing, and without it the agent could not answer which open Issue's work is ready. Adapter-layer branch tools
  once filled the MCP gap; they put a person's work into the agent catalog and were removed (ADR 0051 §2).

<!-- generated: spec-links — do not edit -->
- **Code**: `BranchCardHandler` · `ComponentFactory#buildQuviBotToolHandlers` · `McpServerPromptService` · `McpServerToolService` · `ReadVersionsHandler`
- **Tests**: `BranchAutoClosePreviewTest` · `BranchCardHandlerTest` · `McpPersonDecisionTest` · `McpServerBranchPromptTest` · `ReadVersionsHandlerTest`
<!-- /generated -->

## 4. Contracts

#### SV-C1 · Version-aware operation
- **Applies to**: callers of an operation that reads or writes SL data
- **Rule**: the caller passes the version context explicitly: a main commit's versionId or a branch's
  versionId, nothing in between and no "default". A customer flow passes the current active main's versionId;
  a work context (admin, the operator tools) passes its branch's versionId.
- **Why**: SV-I2 applied at the interface.

<!-- generated: spec-links — do not edit -->
- **Code**: `ContextVersionResolver` · `QuviRuntimeConfigurationProvider`
- **Tests**: `ContextVersionResolverHeadlessTest`
<!-- /generated -->

#### SV-C2 · Branch lifecycle
- **Applies to**: a branch
- **Rule**: fork → edit → merge **or** close. After it ends, no read or write through its versionId has meaning.
  A branch ended by merge is finished; one ended by close keeps its definition data and can be reopened (SV-I26),
  and until then an edit naming it is rejected.
- **Why**: a branch is a workspace (SV-I4).

<!-- generated: spec-links — do not edit -->
- **Code**: `SlBranchService#closeBranch` · `SlVersionDeletionService#retireMergedBranch` · `VersionWriteGuard#rejectIfNotWritable`
- **Tests**: `VersionWriteGuardStatusTableTest`
<!-- /generated -->

#### SV-C3 · A branch's name and description can be edited
- **When**: a branch's name or description (what it changed) is edited after creation
- **If all**:
  - the trimmed name is not empty
  - it is not `main`, ignoring case
  - it does not equal another live branch's name in the Universe, ignoring case, frozen included. An edit that
    keeps the name as it is compares the exact spelling only
  - the branch is not frozen (SV-I10)
- **Then**: edit the label, storing the trimmed value; checks and the duplicate test use it too. versionId,
  branch data and commit chain stay
- **Otherwise**: reject
- **Why**: the name is set when work starts, but what changed shows during the work; with a fixed name the
  only fix is moving data to a new branch, too costly for a label. Every pointer to a branch is a versionId, so
  the name is not identity and only the uniqueness check finds a branch by name. Two names that differ only in case
  read as one to a person who types a branch's name; pairs made before this rule stay editable and can be
  reopened, or nobody could change even their description. `main` is case-insensitive
  because the console conversation's session-branch test reads it so: a branch named `MAIN` would make its session think it sits
  on main and fork anew each turn. Renaming a frozen branch would let the name an approver saw in the list differ
  from the branch applied.

<!-- generated: spec-links — do not edit -->
- **Code**: `LayerVersionRepository#editBranchInfoIfActive` · `SlBranchService#requireNameUnused` · `SlBranchService#updateBranch`
- **Tests**: `SlBranchRenameTest`
<!-- /generated -->

#### SV-C4 · Merge atomicity
- **Applies to**: merge
- **Rule**: merge creates a new commit on main's chain and ends the branch in the same transaction. A successful
  merge's new main contains all the branch's changes.
- **Why**: a half-done merge would leave main and branch disagreeing on what was taken in.

<!-- generated: spec-links — do not edit -->
- **Code**: `SlMergeService#merge` · `SlVersionDeletionService#retireMergedBranch` · `SlVersionDiffApplyService#applyDiff`
- **Tests**: `SameSourceOtherSchemaDiffTest` · `SlVersionManagementTest`
<!-- /generated -->

#### SV-C5 · The conflict gate
- **When**: a branch is merged and main changed after the fork
- **Evaluation**: first matching row, top to bottom

| # | Condition | merge |
|---|---|---|
| 1 | both sides made the same change: both deleted, set overlapping fields to the same value, or each created the entry with the same values (a change carrying no value is never "the same") | yes, not a conflict |
| 2 | both changed the same entry (same identity), including each newly creating it, and some field differs | no until a person resolves it field by field: choosing main's value drops the branch's addition, choosing the branch's merges it over main's |
| 3 | otherwise | yes |

- **Also**: the same for every category. A collection query and its Operator are resolved as one choice
  (CM-I12): where the two sides' queries differ, the Operator is never a field to choose, and if nothing else overlaps
  it is row 3. Likewise, where both sides created a custom context of the same name as different kinds, the kind is a
  field to choose and the apply condition is not: it comes with the chosen kind, since only a skill has one.
- **Why**: passing row 2 would let merge's add step skip the already present row and silently lose the
  branch's value. Making a person choose where nothing differs turns that judgment into noise; startup aligns
  product-owned context on main and live branches to the same value (CTX §4), so treating that as a conflict
  would block every branch's merge after a release that changed standard values.

<!-- generated: spec-links — do not edit -->
- **Code**: `SlMergeCheckService#doCheckConflicts` · `SlVersionDiffApplyService#applyDiff`
- **Tests**: `ConflictGateCrowdedOnOneSideTest` · `CustomContextBranchBirthMergeTest` · `SlMergeCheckServiceTest` · `SlVersionManagementTest`
<!-- /generated -->

#### SV-C6 · A diff with a branch on either side carries no product-owned row
- **Applies to**: diffs against a branch (base↔branch, branch↔main, seen by merge, PR, conflict check and discard)
- **Rule**: they omit product-owned rows, so those rows neither go to main by merge nor return to base by
  discard. A diff between main commits (history) includes them.
- **Why**: startup aligns main and live branches to the same standard value, but the base is an old main commit
  holding the old one; including them would show, after every standard change, a change the branch never made.
  Operators cannot edit those rows on a branch either, so no edit is lost. History must show what startup changed.

<!-- generated: spec-links — do not edit -->
- **Code**: `SeedOwnership` · `SlVersionDiffService#diffVersions` · `SlVersionDiffService#isProductOwned`
- **Tests**: `SeedLoaderTest`
<!-- /generated -->

#### SV-C7 · Cache identity is the versionId
- **Applies to**: caches of SL data
- **Rule**: the cache key is the versionId. An entry is the single source of truth for its versionId while it
  lives and is invalidated when the versionId changes or is deleted.
- **Why**: SV-I5 makes the versionId decide data identity.

<!-- generated: spec-links — do not edit -->
- **Code**: `ActiveMainManifestCache` · `SemanticCacheInvalidator` · `TableRetrieverLoader`
- **Tests**: `RetrievalConfigCommitInvalidationTest` · `SemanticCacheInvalidatorTest` · `SemanticServiceLabelMapsCacheTest` · `SemanticServiceMainManifestCacheTest`
<!-- /generated -->

#### SV-C8 · The runtime configuration's versionId is never empty
- **Applies to**: the runtime configuration built at its entry point
- **Rule**: its versionId is always set at build time: the current active main's for a customer flow, the explicit
  branch versionId for a branch flow. Downstream relies on it being present.
- **Why**: SV-I2 applied directly; guaranteed once at the single entry point instead of null checks spread downstream.

<!-- generated: spec-links — do not edit -->
- **Code**: `QuviRuntimeConfigurationProvider#buildConfiguration`
- **Tests**: `QuviRuntimeConfigurationProviderTest`
<!-- /generated -->

#### SV-C9 · The client type decides the SL access pattern
- **Applies to**: SL data access by a client
- **Evaluation**: first matching row, top to bottom

| # | Condition | reject |
|---|---|---|
| 1 | customer client (a person reading data: the web_quvi chat part's reads, the MCP data surface) with no main | yes, an explicit error, never a silent empty result (SV-I2) |
| 2 | customer client | no: the entry point resolves the userId to the active main's versionId |
| 3 | admin client (web_quvi admin part → admin and SL endpoints) | no: it names the branch or main commit; with no versionId the entry point resolves active main and passes it explicitly downstream. Code Mapping too (CM-C6) |
| 4 | otherwise | — |

- **Also**: neither pattern falls back silently inside a service; null and default are resolved at the entry point.
- **Why**: a person asking questions only needs deterministic operational results and need not know versions; for
  a Universe Admin, version-scoped work is the essence. This is the SL application of AR-I1 and AR-I4: an asker's
  isolation unit is the userId, a Universe Admin's is the Universe they work in.

<!-- generated: spec-links — do not edit -->
- **Code**: `ContextVersionResolver#resolve` · `QuviRuntimeConfigurationProvider#buildConfiguration` · `quvi-data/src/main/java/com/daquv/quvi/controller/SemanticLayerController.java`
- **Tests**: `QuviRuntimeConfigurationProviderTest`
<!-- /generated -->

#### SV-C10 · The runtime build reads wiring, prompts, tools and response formats at the versionId it was given
- **Applies to**: the runtime configuration build path only
- **Rule**: the versionId fixed at build time (SV-C8), a main commit or a branch alike, is passed downstream
  unchanged; downstream looks up exactly that version and never re-resolves main itself. A main commit that is no
  longer the active main is still read as that commit.
- **Why**: wiring, prompts, tools and response formats are per-version rows (SV-A3, SV-I16). Re-resolving main
  downstream would give a run pinned to a former main commit, or a turn that a merge overtakes between two
  lookups, its SL data from one main and its wiring and context from another.

<!-- generated: spec-links — do not edit -->
- **Code**: `NodeConfigResolver#resolve` · `QuviRuntimeConfigurationProvider#buildConfiguration`
- **Tests**: `NodeConfigResolveOnFormerMainCommitTest` · `QuviRuntimeConfigurationProviderTest`
<!-- /generated -->

#### SV-C11 · Discard returns chosen change items to base
- **When**: discard is requested on a branch
- **If all**:
  - the branch is writable (SV-I10)
  - every requested item exists in the branch's diff
- **Then**: discard: the items leave the branch diff; **no new commit** (unlike revert, SV-I6)
- **Otherwise**: reject
- **Also**: prompts, tools, response formats and universe custom context are discard targets, and rebase
  forward-apply covers them too. They were excluded only while applying wrote a deployment-wide row instead of
  the target version; with that row gone, so is the reason, and with no exclusion list the two paths cannot
  diverge again.
- **See**: SV-C12 (dependency expansion)
- **Why**: like SV-I11, silently dropping an item would make the report "discarded" false.

<!-- generated: spec-links — do not edit -->
- **Code**: `SlMergeService#discardBranchChanges` · `VersionWriteGuard#rejectIfNotWritable`
- **Tests**: `BranchDiscardChangesTest`
<!-- /generated -->

#### SV-C12 · Discard expands dependencies as merge does, plus one rule of its own
- **Applies to**: dependency expansion of a discard selection
- **Rule**:
  - discard is merge's exact reverse: merge applies diff(base→branch) to main; discard applies diff(branch→base)
    to the branch. Selected items expand by merge's rules (reviving a semantic table brings its semantic columns)
  - in reverse an "added semantic table" is **the undoing of a semantic table delete**, which cascaded to semantic
    columns and Access Rules, so reviving it brings them along. Forward apply has no such rule: there an added
    semantic table is truly new, and which semantic columns come with it is a choice; pulling them unconditionally
    would break "a PR merge cannot add items not in the fixed selection"
  - only a semantic table's pure children (semantic columns, Access Rules) come along. Joins, expressions and
    context the delete cascaded stay separate diff items to discard one by one; expansion stops where it would chain
- **Why**: pulling joins would chain with "a join pulls both semantic tables" and revive an unchosen semantic table
  on the other side.

<!-- generated: spec-links — do not edit -->
- **Code**: `SlMergeCheckService#expandWithDependencies` · `SlVersionDiffService#buildEntryKey`
- **Tests**: `BranchDiscardChangesTest` · `SlMergeCheckServiceTest`
<!-- /generated -->

#### SV-C13 · Open PR
- **When**: a PR is opened
- **If all**:
  - the selection set has at least one item (the input is a title and the selection set)
- **Then**: open PR: the branch freezes and the selection set is fixed, stored as fingerprints (SV-I9)
- **Otherwise**: reject
- **Why**: a PR with nothing selected proposes nothing.

<!-- generated: spec-links — do not edit -->
- **Code**: `LayerVersionRepository#openPullRequestIfActive` · `PrSelectionMatcher#tokenOf` · `SlPullRequestService#openPullRequest`
- **Tests**: `SlPrFreezeTest`
<!-- /generated -->

#### SV-C14 · Cancel PR
- **When**: the PR's proposer cancels it (SV-I21)
- **If all**:
  - the PR is open
- **Then**: cancel PR: the branch is writable again and the selection set is dropped
- **Otherwise**: reject
- **Also**: review feedback is taken only by cancel → edit → reopen; no state partly lifts the freeze.
- **Why**: an intermediate state would blur SV-I10's guarantee. Reopening means choosing again, which is right
  once the branch has changed.

<!-- generated: spec-links — do not edit -->
- **Code**: `LayerVersionRepository#cancelIfPrOpen` · `SlPullRequestService#cancelPullRequest` · `SlReviewService#requireProposerToCancel`
- **Tests**: `SlPrFreezeTest` · `SlReviewGateTest`
<!-- /generated -->

#### SV-C21 · PR decline
- **When**: someone declines a PR (SV-I23)
- **If all**:
  - the PR is open
  - the actor is a Semantic Layer Maintainer and not its proposer; a proposer is told to cancel instead
  - the reason is not empty
- **Then**: decline PR: the branch ends CLOSED; the selection set, PR title and verdicts stay, and who declined and
  why stand as the PR's last verdict
- **Otherwise**: reject
- **Also**: to try again, the proposer reopens the branch, fixes it and opens a new PR; the decline still stands
  (SV-I21) (ADR vn7zr0).
- **Why**: cancel unfreezes the branch back to the proposer, so done by someone else it would drop the proposer's
  selection and that opening's approvals. Decline ends without handing back, so nothing is dropped, and the record
  it leaves is the answer the proposer receives.

<!-- generated: spec-links — do not edit -->
- **Code**: `LayerVersionRepository#declineIfPrOpen` · `SlPullRequestService#declinePullRequest` · `SlReviewService#recordDecline` · `SlVersionController#declinePullRequest`
- **Tests**: `SlPrDeclineTest`
<!-- /generated -->

#### SV-C15 · PR merge applies a subset of the fixed selection
- **When**: a PR whose approval requirements hold (SV-I13) is merged
- **Rule**: what is applied is a **subset of the fixed selection set**: the approver may leave items out after
  review but never add one not in the fixed selection. That subset and its dependent items go to main; changes not
  applied are dropped as the branch ends.
- **Why**: approval may shrink a proposal, never grow it. Otherwise a change the proposer never put up for review
  would enter operation through the approver's hands, and SV-I10's guarantee would fail even as "approved ⊆ proposed".

<!-- generated: spec-links — do not edit -->
- **Code**: `PrSelectionMatcher#keysNotSelected` · `SlMergeCheckService#expandWithDependencies` · `SlMergeService#partialMerge` · `SlPullRequestService#mergePullRequest`
- **Tests**: `PrSelectionFingerprintTest` · `SlMergeDependencyExpansionTest` · `SlPrSelectionScopeTest`
<!-- /generated -->

#### SV-C16 · The operator screen forks at save time
- **Applies to**: a write from an operator screen (any screen of the console, present or future)
- **Evaluation**: first matching row, top to bottom

| # | Condition | intercept |
|---|---|---|
| 1 | quvi-data did not refuse the write | no |
| 2 | quvi-data refused it as a write aimed at active main (the refusal names that Universe and that main) | yes |
| 3 | otherwise | no: the refusal is shown — a frozen branch's included (SV-I10) |

- **Also**:
  - which writes belong to a version is quvi-data's write guard's call alone, never the screen's. A screen does not test
    whether it stands on main and keeps its edit affordances open there; a new screen gets this behaviour without
    doing anything
  - on a row-2 refusal one shared layer of the console, not the screen, asks the person once, with **a new branch
    name filled in** (`edit-<user>-<date>-vNNNN`, editable). On confirm it forks that branch and sends **the same
    write once more** with only its version changed; on cancel nothing is written and the screen stays as it was.
    The branch sits on the person's operator channel pointer, so later edits go there unasked, and writes of the
    same save that were refused alongside go to the same branch without a second ask
  - a write needing confirmation (delete, turn off) asks confirmation first; the refusal and this ask come after
    it, so cancelling the confirmation leaves no branch. On main it says the change goes into a new Branch
  - a frozen branch (PR open) is the opposite case: the screen may hold writes back and say why, since no
    fork can make that write land
  - the server's write guard is unchanged: a write aimed at main is still rejected. Forking is the screen's
    convenience, not a safety device (MSF-A1)
  - the agent paths (the operator tools, MCP, answering an Issue) fork silently on the server instead (MSF-I2); the Semantic
    Layer's Import from DB into an empty main forks its own branch and merges it after showing its diff, so its write
    never reaches main
- **See**: SV-C17 (landing on main again) · SV-C18 (row ids after fork) · SV-C19 (my branches)
- **Why**: it mirrors GitHub's protected branch, where committing on main offers only "new branch and PR" with a
  name filled in. The judgement sits with the server's refusal because a list kept by each screen drifted: an audit
  found screens that forked, screens that locked main and screens that hid the edit, for writes of the same kind.
  The edit form was filled from main's values, so writing them to another branch would be a blind write over items
  already changed there; a freshly forked branch is main's copy, so resending the same write is not. Not forking
  silently, by the same rule as SV-C20: the agent path's auto-branch (MSF-I2) is silent because the agent must not
  know branches, while a person handles branches and must see the switch. Asking only once, because the console conversation's "new
  branch every turn" regression (MSF-I2) showed that forking without a reuse pointer scatters work across branches.

<!-- generated: spec-links — do not edit -->
- **Code**: `BranchNameGenerator` · `MainVersionNotWritableException` · `SlVersionController#forkProposal` · `VersionWriteGuard#rejectIfNotWritable`
- **Tests**: `BranchNameGeneratorTest` · `VersionWriteGuardCoverageTest`
<!-- /generated -->

#### SV-C17 · Landing on main again does not scatter work
- **Applies to**: an operator who keeps editing from the screen
- **Rule**:
  - each screen write to a branch bumps the operator channel pointer's time, so someone working only on screens
    does not see the pointer expire mid-work. A write is not a branch selection: a live pointer at another branch
    is left alone; an empty or expired one is reset to the branch just written
  - if the screen still lands on main (over an hour idle, another tab opened before forking), the ask first
    offers **writable branches this person created** to move to. Moving does not write this edit (the
    blind write of SV-C16); the screen redraws from that branch's values
- **Why**: two layers keep one person's work on one branch.

<!-- generated: spec-links — do not edit -->
- **Code**: `BranchContextService#touchOperatorBranchForUser`
- **Tests**: `BranchContextServiceTest`
<!-- /generated -->

#### SV-C18 · Screens whose row ids differ per version find the same row after forking
- **Applies to**: the write resent after a fork
- **Rule**: Semantic Layer rows keep their logical id through copy, so only the write's version changes. Agent's
  prompts, tools, response formats and custom context, Code Mapping's mappings and manual values, the Semantic
  Layer's Semantic Context, and Eval Cases get new ids in the copy, so before the write is resent its id is moved to
  the branch's row with the same natural key (prompt: name and description; tool and response format: name; custom
  context and Semantic Context: name within its owner; mapping: Column Hint; value: name and code; Eval Case: its
  display number). The screen that owns those rows supplies that pairing to the shared layer; if no row pairs, the
  write is not resent and its reason is shown.
- **Why**: resending with main's id targets the main row and is refused again.

<!-- generated: spec-links — do not edit -->
- **Code**: `SlVersionDataCopyService#copyVersionData`
- **Tests**: none
<!-- /generated -->

#### SV-C19 · The fork's "my working branches"
- **Applies to**: the choice offered when a write to main is intercepted (SV-C16)
- **Rule**: besides creating a new branch, it offers the writable branches this person created to move to; creating a
  new branch stays the primary choice.
- **Why**: most people create a new branch, and a long list of existing branches as the main choice would turn the
  interception into a branch-picking task.

<!-- generated: spec-links — do not edit -->
- **Code**: `SlVersionController#forkProposal` · `SlVersionQueryService#listBranches`
- **Tests**: none
<!-- /generated -->

#### SV-C20 · A freeze does not move the work context
- **When**: a PR is open on the branch a work channel points at
- **Rule**: the channel keeps pointing at it. Reads are allowed; edits are rejected explicitly. The pointer is
  never moved back to main automatically.
- **Why**: an automatic move would fork later edits to a new branch the user cannot see, and an unobservable
  context move is forbidden, as in the MCP channel's branch ownership. On cancel PR the pointer is still valid and
  editing resumes at once; on merge it is cleaned up as the branch ends.

<!-- generated: spec-links — do not edit -->
- **Code**: `BranchContextService#resolveActiveBranchForUser` · `VersionWriteGuard#rejectIfNotWritable`
- **Tests**: `BranchContextServiceTest` · `McpSessionBranchPinTest`
<!-- /generated -->

## 5. Intended asymmetries / exceptions

#### SV-A1 · Code Mapping: authored parts ride the version axis, collected values are shared
- **Applies to**: Code Mapping
- **Rule**:
  - mapping definitions (Column Hint, description, collection query, Operator, schedule) and manual values go the
    way of other SL data: edited on a branch, shown in diff as `code_mapping` items keyed by Column Hint, and taken
    to main only by an approved PR
  - auto values and collection status are shared by versions, keyed by (Universe, collection query, Operator);
    collection may run on any version, active main included, and is not an edit because it writes only that
    shared place (CM-I1, CM §5)
  - revert restores that point's Code Mapping, as intended: former main commits hold their own copies
- **Why**: half on the axis, Code Mapping was lost twice: a branch holding a fork-time copy overwrote main whole
  at merge and erased manual values main gained meanwhile; then main advance copied rows not in diff, and a revert
  with an old copy erased later mappings. Editing was off the axis while copy and overwrite were on it. Fully on
  it, that premise is gone: main has no direct edit path (SV-I13), and merge applies mapping by mapping, so a
  branch that never touched Code Mapping leaves main's Code Mapping unchanged. "Separate dev and production
  servers make approval unnecessary" no longer holds with approval inside the product. Collected values stay off
  because they are observations whose source of truth is the customer DB; on the axis, merge would overwrite
  main's new observation with the branch's old one, the first loss again.

<!-- generated: spec-links — do not edit -->
- **Code**: `CodeAutoValueStore#fingerprint` · `CodeMappingCollectionService#collect` · `CodeMappingCrudService` · `CodeMappingVersionService`
- **Tests**: `CodeMappingVersionAxisTest`
<!-- /generated -->

#### SV-A2 · Two ways to run versions: branch and checkpoint
- **Applies to**: every versioned resource
- **Rule**:
  - **branch mode**: rows are copied per version, and fork, PR, merge, revert and discard all hold. The SL core
    (semantic table, semantic column, expression, join, Access Rule), prompts, tools,
    response formats, universe custom context, wiring, Code Mapping definitions and manual values, Eval Cases and
    settings live here
  - **checkpoint mode**: linear commits with forward revert, no branch. Resources and Users definitions live
    here: Resources Version (`resources_version.md`) and Users Version (AR-I14), each one chain per deployment,
    not a chain of SL versions
  - a new resource does not choose a mode; it answers two axes: **A, can it be isolated** (does it live inside
    an anchor) and **B, does a gate hold** (a person edits it, it acts on every request, a test verifies it). The
    "not isolable × gate holds" cell (overlay) is **empty**: its four occupants took the Universe anchor and moved
    to the branch cell. Refilling it first requires showing a resource that cannot live inside a Universe yet is
    edited by people and acts on every request. Definitions of that shape, like Tool Policy and DB Source, sit in
    checkpoint, not overlay
- **Why**: such a value cannot be tested separately on a branch, so it needs record and rollback, not isolation.

<!-- generated: spec-links — do not edit -->
- **Code**: `CheckpointVersionService` · `SlVersionCopyRegistry` · `SlVersionDataCopyService#copyContextToVersion`
- **Tests**: none
<!-- /generated -->

#### SV-A3 · Prompts, tools and response formats are copied per version though nearly the same everywhere
- **Applies to**: prompts, tools, response formats
- **Rule**: SL data differs almost wholly per Universe, while these three mostly share content with small
  differences. They are still copied per version: sameness is kept by **seed planting the same values**, and
  isolation comes from rows. Their edit path matches the SL core: never on active main, branch edit → merge, and
  create and delete likewise. The three are handled the same way, so the agent resolver treats them uniformly.
- **Why**: one row per deployment structurally let one Universe's edit change another Universe's answers.
  Create and delete were direct main operations only because a branch had no place for them; it now does. Prompts
  carry most real branch-sandbox use: tools bind handlers (a code change) and response formats are downstream
  schema contracts, so both change less often.

<!-- generated: spec-links — do not edit -->
- **Code**: `PromptManagementService` · `ResponseFormatManagementService` · `ToolManagementService` · `VersionWriteGuard#rejectIfNotWritable`
- **Tests**: none
<!-- /generated -->

#### SV-A4 · Prompts and tools/response formats are identified differently
- **Applies to**: identity of prompts, tools and response formats
- **Rule**:
  - prompt: identified by (name, description), since one agent node switches prompts by purpose (e.g. under
    `sql_agent`, `seed - system`, `seed - user.gettable`, `seed - user.tableselector` and deployment rows). The
    description is part of identity and is not editable; only the content is
  - tool and response format: identified by name alone; the description is editable metadata
  - so a prompt edit tool's description parameter is a disambiguation key for the target, not a new value (BOT §4 (1))
- **Why**: a prompt is a natural-language instruction, and one node choosing different instructions by situation
  is natural. A tool binds to the one place that runs it and a response format to the one place that reads its
  output, so two definitions of one name are structurally impossible.

<!-- generated: spec-links — do not edit -->
- **Code**: `EditContextHandler` · `PromptManagementService#updatePrompt` · `ResponseFormatManagementService#updateResponseFormat` · `SlVersionDiffService#buildEntryKey`
- **Tests**: none
<!-- /generated -->

#### SV-A5 · Documents: what people write rides the axis, the Document set is shared
- **Applies to**: Document Queries, written Document entries, and the Documents they concern
- **Rule**: Document Queries and written entries are per-Version rows like Code Mapping's definitions: forked with the
  Branch, merged by per-item diff with the three-way conflict check, restored by revert, and never written on active
  main (DOC-I9). A Document Query keeps one ref across Versions, so a merge that gives its row a new id, or a rename,
  does not change its Documents. The conflict check pairs Document Queries by that ref: a rename is a change to the same
  entry, so two different new names, or a withdrawal against a rename, are a conflict (SV-C5). Documents, their
  content checksums and their generated entries are shared by every Version and observed from active main's statements
  only; revert does not return them (DOC-A9).
- **Why**: the same split as Code Mapping (SV-A1, CM-I1): authorship needs "who decided what, and who approved it",
  observation is the customer DB's state. Documents are keyed by the statement's ref and the Document Key, never by a
  row id: a row id held across the axis would break at one merge, since rows created by merge get new ids.

<!-- generated: spec-links — do not edit -->
- **Code**: `DocumentQuery` · `DocumentVersionService`
- **Tests**: `DocumentVersionAxisTest`
<!-- /generated -->

#### SV-A6 · Only personal ownership is off the version axis
- **Applies to**: custom context
- **Rule**: what decides axis participation is the ownership axis, not the kind (memory or skill).
  Universe-owned context belongs to the Universe and lives on the version axis; user-owned context hangs on the
  user and needs no axis. One storage place split in axis participation looks like a gap but is intended
  (`agent_custom_context.md`).
- **Why**: users already reach a Universe through Settings; a second axis would make the two negate each other.

<!-- generated: spec-links — do not edit -->
- **Code**: `AgentCustomContextService#forkToScope`
- **Tests**: none
<!-- /generated -->

#### SV-A7 · Universe and DB Source are not versioned
- **Applies to**: Universe, DB Source
- **Rule**: both are global resources; "the SL version serving now" is read from active main directly. Of a
  Universe's settings, only the Effort Preset settings, agent settings, grading defaults and the refusal of statements outside
  the semantic schema live on a version (SV-I18): values that run on the Universe, not what binds it.
- **Why**: a DB Source's connection details (host, port, credential) and the Universe that groups them have a
  lifecycle unlike SL definitions, which follow business intent.

<!-- generated: spec-links — do not edit -->
- **Code**: `DbSource` · `SlVersionQueryService#findMainVersion` · `Universe` · `VersionSettingService`
- **Tests**: none
<!-- /generated -->

#### SV-A8 · Universe is the one isolation axis; SL-managed data adds a versionId chain on it
- **Applies to**: every Universe-scoped entity
- **Rule**:
  - SL-managed (carried by SL export/import): version, semantic table, semantic column, expression, join, Code Mapping, Eval Case,
    wiring, settings and the like; split again by versionId within the Universe
  - not SL-managed (not in export/import): Column Label, Saved SQL, report, dashboard settings and the
    like; directly on the Universe (or user × Universe)
  - which Universe a user stands in is decided by the user's Universe assignment (UNI-I1, UNI-I11)
- **Why**: export/import moves a Universe-level bundle, so what it carries must also carry "which point's
  definition", or the move is incomplete. For the rest a point-in-time snapshot means nothing, and one axis suffices.

<!-- generated: spec-links — do not edit -->
- **Code**: `ColumnLabel` · `SavedSql` · `SlExportImportService#exportVersion` · `SlExportImportService#mergeImport`
- **Tests**: `AgentWiringPortabilityTest` · `CodeMappingPortabilityTest`
<!-- /generated -->

#### SV-A9 · Sharing: data by export/import, system settings by the Universe itself
- **Applies to**: sharing SL between users
- **Rule**:
  - users share SL by pointing at the same Universe, or by SL export on one side and import on the other,
    triggered by a user. Automatic or forced sharing between Universes is not supported
  - system settings are already shared by pointing at the same Universe (UNI-I9), with no cross-Universe
    sharing device. Settings living on a version (SV-I18) ride export/import with SL data
  - the unit for several people working one SL is **different accounts pointing at one Universe**, never one
    shared account. Branches belong to the Universe and are shared across accounts; another's branch is taken
    over by explicit switch. The channel pointer saying "which branch now" is one per account (SV-A12, MSF-I2),
    so a shared account would let one person's switch silently move another's work branch, version line and Eval
    (ADR 0jkuwi)
- **Why**: data-level sharing must be the user's explicit decision for the impact to be traceable; automatic
  sharing lets one user's change silently affect another's results, a production drift risk. The pointer belongs to
  the account, so only one person per account keeps it meaningful.

<!-- generated: spec-links — do not edit -->
- **Code**: `BranchContextService#rememberOperatorBranch` · `BranchContextService#switchBranchForUser` · `QuviBotBranchPointer` · `SlExportImportService#exportVersion` · `SlVersionQueryService#listBranches`
- **Tests**: `BranchContextServiceTest` · `QuviBotBranchPointerStoreTest`
<!-- /generated -->

#### SV-A10 · Audit Log is the audit source for PRs; records on a PR go with its version
- **Applies to**: PR records
- **Rule**:
  - opening, verdicts (approve, request changes, comments), decline, merge and revert are write requests, recorded by
    Audit Log's common entry (AU-I3, AU-I4)
  - the selection set and verdict rows on a PR are working records for the merge decision and for showing the PR. Cancel
    PR drops the selection but keeps verdicts (SV-I21); merge and decline drop neither; they stay on the closed branch row and
    go when that version is deleted
  - main history (`GET /versions/main/history`) reads that row per commit for proposer, last verdicts and who
    merged; if the row is gone those are empty and Audit Log remains
  - they are **never copied** to a new version: following would create choices and approvals no person made
- **Why**: branches are short-lived (SV-I4) and version delete is open, so leaving "who approved when" to rows on
  the version axis would let branch cleanup erase it. The table with no delete operation (AU-I1) holds that answer.

<!-- generated: spec-links — do not edit -->
- **Code**: `AuditLogFilter` · `SlPullRequestService#cancelPullRequest` · `SlReviewService#provenanceOf` · `SlVersionDeletionService#retireMergedBranch`
- **Tests**: `SlReviewGateTest`
<!-- /generated -->

#### SV-A11 · Identity is stored as a fingerprint, but dependency expansion uses raw text
- **Applies to**: selection sets
- **Rule**: storing and matching the selection use fingerprints, but computing the dependent items a selected
  item pulls in uses raw text, because it must parse the structure of item names.
- **Why**: a fingerprint loses structure. Only the storage boundary needs it; fingerprinting the computation
  inside would make dependency expansion impossible. From the code alone this looks like "why not fingerprint everything".

<!-- generated: spec-links — do not edit -->
- **Code**: `PrSelectionMatcher` · `SlMergeCheckService#expandWithDependencies` · `SlMergeService#partialMerge`
- **Tests**: `PrSelectionFingerprintTest` · `SlMergeCheckServiceTest` · `SlMergeDependencyExpansionTest`
<!-- /generated -->

#### SV-A12 · The operator channel has its own branch pointer, the single source of "the branch the operator tools point at"
- **Applies to**: the operator channel pointer, keyed by (userId, universeId)
- **Rule**:
  - it is one row per (userId, universeId) in a table of its own — it expires and every activity moves its time
    (SV-A13), so it is not kept in the session text store (DL-I20) — and it appears in no session index or list.
    Other surfaces (the admin version line, the Semantic Layer screen, the eval page) read **only it**
    (eval: TI-I14)
  - **every path that sets the person's branch aligns the pointer to the same value**: choosing a branch on the version
    line (choosing main points it at main). Missing one path splits two screens the moment that path runs
  - **main is a choice like any branch, so choosing it leaves the pointer at main instead of clearing it.** A cleared
    pointer cannot be told from an expired one, and a screen still showing the previous branch then points it back
    there with its next write (SV-A13). A screen's write leaves a pointer at main alone, as it leaves a pointer at
    any other branch
  - **a pointer to a branch frozen by an open PR stays valid** and reads as that branch (SV-C20); only an expired
    pointer (SV-A13) or one to a stale branch is cleared
  - **the pointer changes no session's work target.** The branch a session actually uses is its own: an MCP session's is
    its channel's pointer (MSF-I2). The operator channel pointer is used only when the reader is another surface. With
    several tabs the last explicit choice wins, and it means nothing more
- **Why**: **a session's own key alone cannot support display.** A branch chosen before any session exists has no key,
  so persistence would be a silent no-op and the server would hold no trace — other surfaces could only show main (an
  incident where eval failed to follow the chosen branch this way). The pointer is the operator's current work target,
  not part of a conversation, so it is held apart from what a session keeps.

<!-- generated: spec-links — do not edit -->
- **Code**: `BranchContextService#openInSession` · `BranchContextService#refreshActiveBranch` · `BranchContextService#rememberOperatorBranch` · `BranchContextService#resolveActiveBranchForUser` · `BranchContextService#switchBranch`
- **Tests**: `BranchContextServiceTest`
<!-- /generated -->

#### SV-A13 · The pointer expires one hour after the last activity
- **When**: a surface reads the operator channel pointer
- **If any**:
  - an hour has passed since the last activity on it
  - the pointer has no recorded time (it predates the time limit)
- **Then**: expire it; it goes back to main
- **Otherwise**: use it
- **Also**:
  - activity is **the person's explicit choice of the branch plus every write an operating screen makes on it**: a person
    who works only in screens is working on that branch, so counting choices only would unpin it mid-work. Renewal
    slides, so **it never expires during work.**
  - **reads of the pointer are not activity.** An open viewer extending it forever would defeat clearing abandoned
    pins. With one source (SV-A12), an extension is seen by every surface; there is no separate state to align.
  - **a pointer at main does not expire**: it pins no work, so there is nothing abandoned to clear, and clearing it
    would let a screen's write point it back at another branch. A merge changes main's version, so the pointer is
    read as main by the branch's name, not by its version.
- **Why**: a pin means "working on this now", not a permanent declaration. Without expiry, a branch cut briefly
  yesterday is still pointed at this morning, and its name on screen alone leads the operator to misread their context —
  a path for hard-to-undo edits piling up on the wrong branch.

<!-- generated: spec-links — do not edit -->
- **Code**: `BranchContextService#touchActiveBranch` · `BranchContextService#touchOperatorBranchForUser` · `BranchContextService#validOperatorPointerBranch`
- **Tests**: `BranchContextServiceTest`
<!-- /generated -->

## 6. Out of scope

- **Versioning of DB Source itself**: connection details are managed globally, apart from SL Version.
- **Versioning of the agent definition**: which nodes run in which order (execution topology) belongs to code
  and has nothing to do with versions. What each node carries (wiring) is a version value (SV-I1).
- **Versioning of user session data**: Workflow, Node, Generation and Log record the operational flow,
  not SL definitions, and are not version-isolated. Their domain intent (four-level cardinality, workflowId
  ownership) is in `trace.md`.
- **Versioning of Column Label and the text store**: labeling and split text storage are Universe-level and
  infrastructure-level, not part of SL definitions.
- **Custom context is not out of scope**: operator-owned rows of either kind use the same branch mode as prompts,
  tools and response formats: own rows per version, with fork, diff, merge and discard. Diff looks at three fields
  (body, active state, apply condition), and items created or deleted on a branch cross as ADDED and DELETED.
  Agent types and load nodes stand separately as wiring items (SV-I16), one per version, keyed by name.
  Personally owned rows are off the axis (SV-A6). It is not a node-config cache invalidation target either:
  custom context is read at every query. It is on the axis because operators are who actually write it, and with
  no version scope a skill change would not show in diff.

## Appendix

### Open questions

- **SV-I4 — may several people work one live branch at once?** "A live branch is always one user's work context"
  reads either as one user at a time, with an explicit switch handing it over (SV-A9), or as a branch any number of
  accounts write concurrently, which "the proposer includes anyone who wrote to the branch" (SV-I13) suggests.
  Today the write guard does not check who created the branch.

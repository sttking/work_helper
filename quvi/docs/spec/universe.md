# Universe — Business Intent

> ID prefix: UNI
> Related: ADR [0087](../adr/0087-tenancy-model-universe-over-sources.md) (the membership model),
>   ADR [0109](../adr/0109-settings-follow-the-universe-axis.md) (settings follow this axis),
>   ADR [0094](../adr/0094-saved-artifact-execution-coordinate.md) (the execution coordinate of saved artifacts),
>   `db_connection.md` (one source's registration and state), `sl_version.md` (Version isolation inside a
>   Universe), `semantic_layer.md` (which source a semantic table points at: the authoring coordinate),
>   `federation.md` (a question spanning sources), `auth_and_roles.md` (the permission boundary a Universe doubles as)

## 1. Purpose / Why

Customer data does not always sit in one backend. When one question spans two data sources, the two must share
one Semantic Layer and be evaluated against one answer distribution. With the data source as the unit, that
question has no owner: nobody can say which Semantic Layer owns it.

The Universe is that owner. What a user sees, where the Semantic Layer stands and what the answer sets gather
around are all fixed by one Universe. A data source is material a Universe wraps, not a boundary in itself.

This domain owns **the problems that arise only because a Universe holds several sources**: what a Universe's
identity is, which Universe a user stands in, and which source a statement runs on. One source's properties
(dialect, connection, state) and how a join across sources runs belong to other domains (§6).

## 2. Vocabulary

### States

| State | Meaning |
|---|---|
| DELETING | The Universe is being dissolved. Every write that targets it is refused (UNI-I12). |
| unassigned | The user has no assignment. A state, not an error: the user stands in the default Universe (UNI-I11). |
| placeless | The user's effective Universe is empty: no assignment and no default Universe. Only such a user may do first assembly (UNI-I13). |

### Actions

| Action | Meaning |
|---|---|
| assemble | Pick sources and make a Universe of them. |
| assign | An operator sets the Universe a user stands in. The user's data boundary and tuning unit move together. Assigning oneself is switching. |
| dissolve | Delete one Universe and what accumulated in it. Irreversible. |
| rename | Change a Universe's name. Its anchor (universeId) and source set stay. |
| designate | A statement names its own source. A statement designates by the semantic tables it references. |
| derive | Resolve a coordinate from the Universe without designation. Holds only when there is exactly one answer. |
| resolve | Settle an effective value: a statement's coordinate, a user's Universe, or one setting item. |
| record | Write a coordinate into a stored row. |
| leave empty | Leave a value or a row's coordinate unset and carry on. |
| refuse | Answer with an explicit error and do nothing. |
| create | Create an account. |
| save | Store an Assignment Condition. |
| audit | Write one Audit Log line. |

### Other terms

- **Universe**: the unit in which a Semantic Layer, an answer distribution and a user boundary stand together.
  It wraps one or more sources.
- **source**: one data source a Universe wraps.
- **operator**: whoever performs operations on a Universe itself, in two tiers: deployment-wide (System Admin,
  Access Admin) and one Universe (a Universe Admin, for the Universe it stands in). UNI-I1 says who does what.
- **Signup Code**: a secret an Access Admin issues on quring for signing up (PID-I24). It carries the role set its signer gets and the
  Universe its signer stands in (PID-I8).
- **coordinate**: the source a statement runs on. **default coordinate**: where a statement that designates no
  source runs (UNI-I4).
- **Universe settings**: values applied to every query on that Universe: Retrieval breadth, Node wiring,
  evaluation criteria, and whether statements outside the semantic schema are refused. All four are values of
  that Universe's Semantic Layer Version (UNI-I9).
- **deployment settings**: what one installation can reach. One set, however many Universes there are.
- **Prospector default**: how Prospector reads this Universe's turns (on/off, read scope, schedule, LLM, Suggestion
  kinds) and which LLM names a Universe Admin may pick for their own turns. **Prospector overlay**: the items a Universe
  Admin filled for their own turns on top of it (UNI-I17).
- **default Universe**: where a user with no assignment stands. The deployment sets one.
- **effective Universe**: a user's Universe as UNI-C8 resolves it.
- **Assignment Condition**: UNI-I15. **Semantic Table Owner**: UNI-I16.

## 3. Invariants

#### UNI-I1 · A user is attached to one Universe, never to sources, and that Universe's operator sets it
- **Applies to**: which Universe a user stands in, and operations on a Universe itself
- **Evaluation**: first matching row, top to bottom

| # | Condition | assemble | dissolve | assign | rename |
|---|---|---|---|---|---|
| 1 | the caller is System Admin | yes | yes | yes, to any Universe | yes, any Universe |
| 2 | the caller is Access Admin | only first assembly (UNI-I13) | no | yes, to any Universe; itself only where it already stands | no |
| 3 | the caller is Universe Admin **and** the target is the Universe the caller stands in | only first assembly | no | yes, unless the user stands in another Universe | yes |
| 4 | otherwise | only first assembly | no | no | no |

- **Also**:
  - A user picks neither a source nor their own Universe; it is assigned. **Nobody reaches another's Universe.**
  - A name belongs to the Universe itself, not to what accumulated in it, so renaming follows the Universe's own
    operations: System Admin renames any Universe, a Universe Admin only its own.
  - The judgment is "is the target the Universe I stand in", not the role. The caller's Universe is derived
    from identity only: reading a value the request carries as the caller's Universe would make the gate take
    the value it checks from the party it checks.
  - **Two refusals inside the assign column.** Moving oneself into another Universe is System Admin only: an
    Access Admin's any-Universe assignment is the work of standing *others*, and standing oneself would make the
    person who gives roles work on that Universe's customer data, the two things this split keeps apart. And a
    caller who does not see every Universe cannot take a user who stands in another Universe: that user's Universe
    is decided by the operator there, and only System Admin and Access Admin move them. A user with no assignment
    is not "standing in another Universe" (the default Universe does not count), so any assigner may stand them.
    Keeping oneself where one already stands is not a move.
  - A Universe Admin gets a new Universe only by first assembly; assembly in general and dissolution stay with System
    Admin. Open assembly would leave Universes their maker can neither stand in (one Universe per user) nor
    assign, and no list flags them.
  - **The place can be set before the person**: whoever signs up with a Signup Code carrying a Universe stands
    there on arrival (PID-I8). A Signup Code can carry exactly the Universes its issuer can assign.
  - **The operator's hand can be set in advance**: an Assignment Condition assigns when the requester's
    organization attributes arrive, only on paths where one subject set both identity and Request Attribute (UNI-I15).
  - Neither of the last two is an exception: the operator still chose; the signer or requester never saw a
    Universe list, never chose one.
- **Why**: if users picked sources, a question across sources could not be asked at all (either choice leaves
  half of it outside), and picking less than a Universe splits what one is tuned on from what one sees. If users
  picked their Universe, the value the Universe gate checks would be written by the checked party, a check that
  always passes; and picking a Universe was in practice the account maker's work (AR-I5). Assignment is delegated to the
  Universe Admin because one central person cannot know who in fifty teams must see what; the number of deciders
  widened, not their nature. Dissolution is not delegated because it alone is irreversible: a wrong assignment is
  undone by assigning again, a wrong dissolution by nothing.

<!-- generated: spec-links — do not edit -->
- **Code**: `SecurityConfig` · `SetupService#connectDataSource` · `SetupService#testDataSource` · `UniverseCrudService#assign` · `UniverseCrudService#rename` · `UniverseScopeGuard#requireAssigner`
- **Tests**: `SetupRecoordinateStaysInOwnUniverseTest` · `UniverseAssemblyTest` · `UniverseAssignerGateTest` · `UniverseRenameTest`
<!-- /generated -->

#### UNI-I2 · The set of sources a Universe holds is its identity
- **Applies to**: a Universe after assembly
- **Rule**: no source is added or removed after assembly. A different composition is a different Universe, not a
  change to this one.
- **Why**: Semantic Layer history and the answer distribution accumulate in a Universe. If a source could join
  later, nobody could say which composition that accumulation belongs to; the same question's answer would split
  at the change without looking like an error. The cost, separate history per combination, is cheaper than
  an accumulation nobody can account for.

<!-- generated: spec-links — do not edit -->
- **Code**: `ResourcesRestorer` · `UniverseCrudService#rename` · `UniverseService#bindDbSource`
- **Tests**: `UniverseRenameTest`
<!-- /generated -->

#### UNI-I3 · Two rules resolve a coordinate, split by whether it stays in a row
- **Applies to**: every coordinate
- **Evaluation**: first matching row, top to bottom

| # | Condition | resolve |
|---|---|---|
| 1 | the statement designates a source | the designated source (UNI-I5) |
| 2 | derivation holds | the derived source |
| 3 | the coordinate stays in a row | none: designation is required; the row's coordinate is left empty (UNI-C6) and running the row is refused (UNI-A1) |
| 4 | otherwise | the default coordinate (the coordinate is used for execution, then discarded) |

- **Why**: the two lacks cost differently. A wrongly derived coordinate fixed in a row shows up later as an empty
  or different result, a *wrong success*, so refusing is cheap. Treating execution coordinates as strictly would
  let no statement start in a Universe with two or more sources, killing every multi-source Universe. Mixing the
  rules gets each one's worst: a wrong source silently saved, or no question possible.

<!-- generated: spec-links — do not edit -->
- **Code**: `DbSourceService#bindingIdForTurn` · `SavedSqlBindingService` · `SavedSqlService#save` · `SemanticSqlGateway#rewrite`
- **Tests**: `McpDataEndpointServiceTest` · `McpEventConditionUndesignatedSourceTest` · `SavedSqlExecutionTargetTest`
<!-- /generated -->

#### UNI-I4 · The default coordinate is the first DB Source in assembly order
- **Applies to**: every Universe
- **Rule**: the default coordinate is the first DB Source in the order the Universe bound its sources. No
  operator sets it. The source set is fixed (UNI-I2), so the default coordinate is the same for the Universe's life.
- **Why**: a setting surface brings upkeep and a place to go stale, while the value only decides where a
  statement that designates nothing goes. Designation beats it (UNI-I5), so a wrong value never blocks a query.
  Assembly order is always set with nobody maintaining it, and never shifts.

<!-- generated: spec-links — do not edit -->
- **Code**: `UniverseCrudService#create` · `UniverseService#defaultDbConnectionForUniverse`
- **Tests**: none
<!-- /generated -->

#### UNI-I5 · Designation beats the default coordinate
- **Applies to**: every statement
- **Rule**: the default coordinate is used only for a statement that designates no source.
- **Why**: without this order the default coordinate would be the *only* destination, and a multi-source
  Universe would shrink to one whose first source alone can be queried. UNI-I4 can be cheap only because of this.
- **Also**: the same physical table name in two sources is told apart by the semantic table name, or by the source
  the caller is pinned to. When neither says which, the statement is rejected — the first semantic table's source is
  never taken.

<!-- generated: spec-links — do not edit -->
- **Code**: `SemanticSqlGateway#rewrite` · `SqlSourceRouter#route` · `StatementTargetResolver#resolve`
- **Tests**: `DbBrowseSourceDesignationTest` · `DesignatedSourceIsNeverReplacedByDefaultTest` · `SqlSourceRouterTest`
<!-- /generated -->

#### UNI-I6 · A coordinate is unresolvable only when the Universe holds no DB Source
- **When**: a coordinate is resolved
- **If all**:
  - the Universe holds no DB Source
- **Then**: resolve no coordinate (UNI-A3 says what each channel does next)
- **Otherwise**: resolve one. Several sources are not a lack.
- **Why**: "several, not narrowed to one" and "nowhere to go" are different states. Reading the first as a lack
  reports a normal setup as a configuration error, which the operator cannot fix because nothing is wrong.

<!-- generated: spec-links — do not edit -->
- **Code**: `DbSourceService#defaultDbSourceForTurn` · `DbSourceService#getActiveDbSourceByUserId`
- **Tests**: none
<!-- /generated -->

#### UNI-I7 · Every surface that records a coordinate in a row has a designation entry
- **Applies to**: every storage surface that keeps a coordinate
- **Rule**: no surface has only derivation and no place to receive a designation. The entry is filled by a caller
  that knows where the statement ran; that is a record, not a derivation, so it does not break UNI-I3.
- **Why**: UNI-I3's refusal holds only when designation is a real alternative. Without the entry, such a surface
  makes only coordinate-less rows in a multi-source Universe, each refused at execution, and saving again derives
  the same, so the refusal is a dead end. Saved SQL (the DB screen's and report datasets' alike) was in this state: "save again to keep the
  coordinate" was never true in a Universe with several sources.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpDataEndpointService` · `SavedSqlBindingService` · `SavedSqlService#save`
- **Tests**: `DbBrowseSourceDesignationTest` · `SavedSqlExecutionTargetTest`
<!-- /generated -->

#### UNI-I8 · A missing derived value that stays in no row does not stop the work
- **When**: work needs a derived value that is not kept in a row (dialect, display)
- **If all**:
  - the coordinate cannot be resolved
- **Then**: leave empty that value only, and continue the work
- **Otherwise**: derive the value from the coordinate
- **Why**: these values bear on a result's accuracy, not on whether it runs. Stopping would remove a whole
  feature from multi-source Universes, and that loss looks like an empty result, not a failure; the expression
  label index sat silently dead this way.

<!-- generated: spec-links — do not edit -->
- **Code**: `ExpressionEvalCaseLabelLoader` · `ExpressionReferenceIndexLoader` · `SlAnalyzerContext#resolveDialectForVersion`
- **Tests**: `ExpressionEvalCaseLabelLoaderTest` · `SlAnalyzerDialectScopeTest`
<!-- /generated -->

#### UNI-I9 · A Universe is also the unit for sharing settings
- **Applies to**: Retrieval breadth, Node wiring, evaluation criteria, and whether statements that
  reference anything outside the semantic schema are refused (SL-I69)
- **Rule**: these are set per Universe, never per user. All four are values of that Universe's Semantic Layer
  Version: changed on a branch, raised to main by Pull Request, and read by the queries and tests that run on
  that Version (SV-I1). For the refusal a Version with no value refuses, and it changes only by a person's
  confirmation, on a confirmation card or the screen (UX-A13).
- **Why**: each is set *for that Universe's data*: how much Retrieval covers
  this catalog, which wiring runs on this Semantic Layer, which columns of it statements may reach. Per user, two
  people on one Universe get different answers to one question and neither is wrong, so nobody notices; every new
  account must set them from scratch; and a user with no right to set them cannot start.

<!-- generated: spec-links — do not edit -->
- **Code**: `SettingService#updateSettingFields` · `UniverseConfigService#assemble` · `VersionSettingService`
- **Tests**: `UniverseConfigAssemblyTest` · `VersionSettingsOnVersionAxisTest`
<!-- /generated -->

#### UNI-I10 · A Universe Admin keeps a Prospector overlay of their own; empty is normal
- **Applies to**: Prospector overlays
- **Rule**: only filled items override the Universe's value; the rest come from the Universe (UNI-C7 · UNI-I17).
  Only a person holding the Universe Admin role (a System Admin holds what it does, AR-I1) keeps a Prospector
  overlay; anyone else's turns follow the Prospector default.
- **Why**: a Prospector overlay concerns Suggestions, which only people who judge them see (SG-I7), so only they
  keep one. It is cheap because it works empty: if it were a default, every account would fill it and UNI-I9's
  saving would vanish.

<!-- generated: spec-links — do not edit -->
- **Code**: `ProspectorSettingsService#holdsUniverseAdmin` · `ProspectorSettingsService#resolve`
- **Tests**: `ProspectorSettingsLayeringTest`
<!-- /generated -->

#### UNI-I11 · An unassigned user stands in the deployment's default Universe
- **Applies to**: users with no assignment
- **Rule**:
  - an empty assignment is the state unassigned, not an error (UNI-C8)
  - the default Universe cannot be dissolved (UNI-C11 row 2)
  - someone who signed up with a Signup Code never uses this: the code already set the place (PID-I8). It
    serves accounts born without one and actors who enter by delegation without prior registration
  - no Assignment Condition being true leaves this untouched: the assignment stays as it was, and someone
    with none still stands here. A condition moves an assignment; it never empties one
- **Why**: **a safety net, not a split of responsibility**; the assigner is already fixed (UNI-I1). It fills a
  *gap in time*: from account creation to assignment, and actors with nothing to assign beforehand (chat
  sessions and the like). Without it all their queries die without a coordinate, indistinguishable from "no
  permission". Dissolving the default would strand every unassigned user, seen as empty results, not errors.

<!-- generated: spec-links — do not edit -->
- **Code**: `SettingService#universeIdOf` · `UniverseAssignmentService#reassign` · `UniverseDeletionService`
- **Tests**: `DefaultUniverseResolutionTest` · `UniverseAssignmentConditionTest` · `UniverseTeardownTest`
<!-- /generated -->

#### UNI-I12 · A Universe being dissolved takes no assignment, edit or assembly, with no role exception
- **Applies to**: a Universe in DELETING
- **Rule**: dissolution commits step by step, and the DELETING mark is set first (UNI-C12). While it stands,
  every write targeting the Universe is refused for **everyone, System Admin included**.
- **Why**: in one transaction, a Universe that fails the same way every time could never be removed, so each
  step commits and is idempotent and an interrupted dissolution resumes. The price is that a half-removed
  Universe exists, and a row written in that window lands in a step already passed and survives the rerun.
  The one who dissolves is someone who can write to it, so exempting them lets through the very case the mark blocks.

<!-- generated: spec-links — do not edit -->
- **Code**: `UniverseAssignmentService#save` · `UniverseCrudService#assignInternal` · `UniverseDeletionService` · `UniverseScopeGuard#requireUniverse` · `quvi-agent/src/main/java/com/daquv/quviagent/account/LoginService.java` · `quvi-agent/src/main/java/com/daquv/quviagent/account/MyAccount.java`
- **Tests**: `AnomalyWatchSchedulerDeletingTest` · `CollectionDuringDissolutionTest` · `DocumentIndexDissolvingTest` · `DriftWatchDissolvingTest` · `EvalRunResultDuringDissolutionTest` · `SeedLoaderTest` · `UniverseAssignmentConditionTest` · `UniverseAssignmentDuringDissolutionTest` · `UniverseTeardownTest`
<!-- /generated -->

#### UNI-I13 · A placeless user may set up their own first Universe, once
- **When**: a user calls first assembly (UNI-C2)
- **If all**:
  - the user is placeless: no assignment **and** no default Universe (UNI-I11)
- **Then**: assemble and assign as one operation
- **Otherwise**: refuse. Moving a Universe stays with its operator (UNI-I1).
- **Also**:
  - a user a System Admin issued an account to but has not assigned takes this path: for them the assignment
    gap really is an unfinished install, which otherwise shows as a blank screen. So does the first administrator
    born by bootstrap (PID-I39).
  - **no deployment toggle opens or closes it.** Setting a default Universe already declares "the assignment gap
    here is normal, not an unfinished install" (UNI-I11), so nobody doing first assembly there is the deployment's
    choice. A toggle would hold the same declaration in a second place; where the two disagree, users build their
    own Universes beside the one the operator set up.
  - assembly and assignment are one operation: split, a user who stops after assembling leaves a Universe
    nobody stands in and a source nobody uses, which no list flags and nobody cleans up.
- **Why**: UNI-I1 prevents *the one who reaches choosing what to reach*; that risk exists only when someone
  already standing somewhere moves. A placeless user has nowhere to move from and no one else's Universe to
  eye: the gate has nothing to check yet. Without this, a self-created account can do nothing until a System
  Admin steps in, seen as a blank screen, not "no permission". Once only keeps it cheap: from the second time the
  rule is exactly UNI-I1. No ADR yet; one is written once this decision has gathered real data.

<!-- generated: spec-links — do not edit -->
- **Code**: `SettingService#universeIdOf` · `SetupService#connectDataSource` · `UniverseCrudService#createForFirstUser`
- **Tests**: `SetupDeploymentDefaultUniverseTest` · `UniverseFirstAssemblyRaceTest` · `UniverseFirstAssemblyTest`
<!-- /generated -->

#### UNI-I15 · Each Universe may hold one Assignment Condition, which assigns in the operator's place
- **Applies to**: Assignment Conditions
- **Rule**:
  - an operator writes in Request Attributes who stands in this Universe (`{{deptCd}} IN ('0215','0301')`); when
    those Request Attributes arrive, quvi-data reads the conditions and moves the person (UNI-C9). The chooser does
    not change: the operator wrote it, and the requester never saw or chose it (UNI-I1)
  - **it lives on the Universe**: one per Universe, gone when the Universe is dissolved
  - **it is not SQL**: it uses the same grammar and judge as AS's `deny`, is spliced nowhere, and is only read as
    true or false. **It cannot use columns**: at judgment time there is no connection; choosing which connection
    to look at is what this judgment does
  - it is judged only on paths where **one subject established both identity and Request Attribute**: login
    (claims the IdP verified) and front authentication (the deployment owns the trust basis). Front
    authentication reaches quvi-data as API Key + `X-Quvi-User-Id`, and an API Key is one kind with no user bound
    (AR-C18), so quvi-data cannot tell the front from another holder of the key: **the API Key holder is trusted as
    the front**, and who holds the key is the deployment's to keep. Never where a signed-in person's session is
    the caller: that person writes the Request Attribute header themselves
  - the move itself goes through UNI-C3 (refused while DELETING or with an inactive source): the condition
    changes who calls, not what is checked
  - **it never moves roles**, only the place. Roles from the IdP are role mapping's work (AR-I8); both run on
    the same login path but are judged apart
  - ADR 0165 records the decision
- **Why**: most department moves keep the Universe; row permissions re-judge with the new Request Attribute
  value. What remains, moves between business areas, leaves a person seeing **the wrong Universe's data** until an
  operator moves them, and that looks like a different answer, not "no permission". A Signup Code cannot fill
  this gap: it acts once at signup and the move comes later. Judging only where one subject set both values keeps
  "the caller's Universe derives from identity only" (UNI-I1); open to a session, the person would write the
  header and move their own data boundary. The API Key holder is trusted because it can already name any user and
  their roles (AR-C18): this door adds no reach the key does not already have. A flat mapping table would outlive dissolution with dead rows no list flags. Moving
  roles too would make fixing "where one stands" also change "what one can do"; roles come from a mapping that
  excludes deployment-wide roles (ADR a9l6pt).

<!-- generated: spec-links — do not edit -->
- **Code**: `SecurityConfig` · `UniverseAssignmentService#reassign` · `UniverseAssignmentService#save` · `UniverseController#reassignByAttributes`
- **Tests**: `AssignmentConditionEntryTest` · `ReadOnlyPostMatcherTest` · `UniverseAssignmentConditionTest`
<!-- /generated -->

#### UNI-I16 · Each Universe holds the Semantic Table Owners of its semantic tables
- **Applies to**: Semantic Table Owners
- **Rule**:
  - every semantic table has Semantic Table Owners who keep looking after it (business or IT, several); SV-I13 makes
    the merge judgment
  - managing them is operation inside the Universe: it takes the Universe gate (one stands there to change
    them), and they go when the Universe is dissolved
  - a Semantic Table Owner names its semantic table by a coordinate that crosses Versions (source, table name)
  - a Semantic Table Owner stands in that Universe and holds a role that can judge a Pull Request (Semantic Layer
    Editor, Approver or Maintainer, or Universe Admin). Deleting a person removes their Semantic Table Owner
    designations
  - the number of approvals needed is not a Universe setting: the roles given to people decide whether a second
    person is required (ADR k3mw7q). The per-Universe required-approval count kept in the schema is not read
- **Why**: semantic table rows are copied per Version, so only a cross-Version coordinate keeps the owner on the
  semantic table.

<!-- generated: spec-links — do not edit -->
- **Code**: `SlReviewService` · `SlTableOwnerService#replaceOwners` · `UniverseConfigTeardown`
- **Tests**: `SlReviewGateTest` · `SlTableOwnerSchemaTest`
<!-- /generated -->

#### UNI-I17 · Each Universe holds a Prospector default, outside the Version axis
- **Applies to**: Prospector defaults and overlays
- **Rule**:
  - the Universe Admin sets the Universe's Prospector default, including whether Prospector is on; it is off until
    set, and a Universe that has never set it reads nothing
  - a Universe Admin may fill, for their own turns, any of read scope, schedule, LLM and Suggestion kinds, and may
    turn Prospector off for their own turns; each filled item overrides the default on its own, and an off default
    wins over every overlay
  - the LLM is a model name; an overlay picks only from the names the default opens, and
    an empty LLM means the Prospector node's model
  - neither is a Version value: changing one takes effect at once without a Branch, and dissolution removes the
    default and how far its turns were read, never a person's overlay
  - the list of turns Prospector read and the list of LLM choices are read by a Universe Admin or a System Admin; no
    other role, the Auditor included, has them
- **Why**: Prospector operates the Suggestion queue rather than answering on the Universe's data, so the Version
  axis (UNI-I9) gives it nothing to review. A Branch would only delay turning it off.

<!-- generated: spec-links — do not edit -->
- **Code**: `ProspectorController` · `ProspectorSettingsService#deleteUniverse` · `ProspectorSettingsService#layer` · `ProspectorSettingsService#saveDefault` · `ProspectorSettingsService#saveOverlay`
- **Tests**: `ProspectorSettingsLayeringTest`
<!-- /generated -->

## 4. Contracts

#### UNI-C1 · assembly
- **When**: a caller assembles a Universe from a source set
- **If all**:
  - the caller is System Admin (UNI-I1)
- **Then**: assemble a Universe whose identity is that set (UNI-I2); the order sources are given in sets the
  default coordinate (UNI-I4)
- **Otherwise**: refuse (first assembly is UNI-C2)
- **Also**: a second Universe with the same source set is allowed.
- **Why**: growing a different Semantic Layer from the same material is a legitimate intent.

<!-- generated: spec-links — do not edit -->
- **Code**: `UniverseCrudService#create` · `UniverseScopeGuard#requireSystemAdmin` · `UniverseService#defaultDbConnectionForUniverse`
- **Tests**: `UniverseAssemblyTest`
<!-- /generated -->

#### UNI-C2 · first assembly
- **When**: a caller asks for first assembly with (name, one source)
- **If all**:
  - the caller is placeless (UNI-I13)
- **Then**: assemble through the same path as UNI-C1, and assign the caller to it in the same transaction
- **Otherwise**: refuse
- **Also**: it takes no target user; one that did would be an assignment, not first assembly.
- **Why**: a separate assembly path would leave Universes made this way thin whenever assembly grows (initial
  Version, default context seed).

<!-- generated: spec-links — do not edit -->
- **Code**: `SetupService#connectDataSource` · `UniverseCrudService#createForFirstUser`
- **Tests**: `UniverseFirstAssemblyTest`
<!-- /generated -->

#### UNI-C3 · assignment
- **Applies to**: assigning a target user to a Universe
- **Evaluation**: first matching row, top to bottom

| # | Condition | assign |
|---|---|---|
| 1 | UNI-I1 does not allow the caller, including its two refusals (oneself into another Universe; a user standing in another Universe, by a caller who does not see every Universe) | no: refuse |
| 2 | the Universe does not exist | no: refuse |
| 3 | the Universe is DELETING | no: refuse (UNI-I12) |
| 4 | any source of the Universe is inactive (DB-I6) | no: refuse |
| 5 | otherwise | yes: the user's data boundary and tuning unit move together |

- **Also**:
  - a Universe the request carries never changes row 1: the caller's Universe derives from identity only
  - assigning oneself is switching, a System Admin's only way to edit another Universe's contents: gates
    inside a Universe have no role bypass (AR-I1)
  - account creation that carries a Universe takes this path in the same transaction
- **Why**: writing an assignment directly skips what is checked here (existence, dissolution, source state),
  and an account is born that dies only at its first query.

<!-- generated: spec-links — do not edit -->
- **Code**: `UniverseCrudService#assign` · `UniverseCrudService#assignInternal` · `UniverseScopeGuard#requireAssigner`
- **Tests**: `UniverseAssemblyTest` · `UniverseAssignerGateTest`
<!-- /generated -->

#### UNI-C5 · coordinate of a new turn
- **When**: a new turn starts
- **If all**:
  - derivation from the user's Universe holds
- **Then**: resolve the turn's coordinate to the derived source
- **Otherwise**: resolve it to the default coordinate; it fails only as UNI-I6 says
- **Also**: this is the turn's *starting point*, not its destination: a statement that designates a source runs
  there (UNI-I5).
- **Why**: UNI-I3 row 4; a turn's coordinate is used for execution only.

<!-- generated: spec-links — do not edit -->
- **Code**: `DbSourceService#defaultDbSourceForTurn`
- **Tests**: none
<!-- /generated -->

#### UNI-C6 · recording a saved artifact's coordinate
- **Applies to**: saving something with an optional designated coordinate
- **Evaluation**: first matching row, top to bottom

| # | Condition | record |
|---|---|---|
| 1 | a source is designated **and** it is bound to the user's Universe | yes, the designated source |
| 2 | a source is designated | no: refuse |
| 3 | derivation holds | yes, the derived source |
| 4 | otherwise | no: leave empty |

- **See**: UNI-I7 (every such surface has a designation entry)
- **Why**: neither the type nor a DB constraint catches another Universe's binding, so this check is the only one.

<!-- generated: spec-links — do not edit -->
- **Code**: `DbSourceService#bindingIdForTurn` · `DbSourceService#defaultBindingIdForTurn` · `ReportDatasetSource` · `SavedSqlBindingService` · `SavedSqlService#save`
- **Tests**: `DbBrowseSourceDesignationTest` · `ReportDatasetSourceTest` · `SavedSqlExecutionTargetTest` · `SavedSqlStoredFormTest`
<!-- /generated -->

#### UNI-C7 · resolving settings
- **Applies to**: each setting item, on its own
- **Evaluation**: first matching row, top to bottom

| # | Condition | resolve |
|---|---|---|
| 1 | Node wiring sets the item for the node that runs | the node value |
| 2 | the Universe settings have it (the value of the Version the query runs on) | the Universe value |
| 3 | otherwise | the deployment default |

- **Also**: when a question runs on an Effort Preset, a node's thinking level for that preset resolves before row 1
  (PL-I15).
- **Why**: an item an operator set on a node fits that node's job (a light routing step thinking little), so it
  wins over the Universe's value for that node alone, and the other items stay as the Universe set them.

<!-- generated: spec-links — do not edit -->
- **Code**: `UniverseConfigService#assemble`
- **Tests**: `EffortPresetSetsOnlyItsNodesTest` · `UniverseConfigAssemblyTest`
<!-- /generated -->

#### UNI-C8 · resolving a user's Universe
- **Applies to**: a user
- **Evaluation**: first matching row, top to bottom

| # | Condition | resolve |
|---|---|---|
| 1 | the user has an assignment | that Universe |
| 2 | the deployment has a default Universe | the default Universe (UNI-I11) |
| 3 | otherwise | none: treated as an unresolvable coordinate (UNI-A3) |

- **Why**: an empty assignment is a state with a fallback, not an error (UNI-I11).

<!-- generated: spec-links — do not edit -->
- **Code**: `SettingService#effectiveUniverseId` · `SettingService#universeIdOf`
- **Tests**: `DefaultUniverseResolutionTest`
<!-- /generated -->

#### UNI-C9 · assignment by condition
- **When**: an entry where one subject established both identity and Request Attribute (UNI-I15) brings a user
  and that request's Request Attributes
- **Evaluation**: first matching row, top to bottom, over every Universe's Assignment Condition

| # | Condition | assign | audit |
|---|---|---|---|
| 1 | no condition is true | no | no |
| 2 | two or more are true **and** the user already stands in one of them | no | no |
| 3 | two or more are true | no | yes |
| 4 | the one true condition's Universe is where the user already stands | no (idempotent) | no |
| 5 | otherwise | yes (exactly one is true), through UNI-C3 | yes: the Actor is the condition, not a person |

- **Also**: whoever is not moved stays where they stand. A user with no account is not created. Front
  authentication brings a judgment when the person first stands in a session and when the front's Request
  Attributes change, the cycle of a login: an assignment is stored state, not measured again per request
  (ADR 0165), so an edited Assignment Condition reaches that person at the next session or attribute change.
- **See**: AU-I2, AU-I5 (what the Audit Log keeps)
- **Why**: Universe's safe direction is the opposite of permission's: an undecided permission can close, but a
  Universe has nothing to close, and a wrong pick shows the wrong data. So when it cannot pick it does not, and
  "the assignment as it was" is an observable state. None true is not a block but a person outside this axis;
  logging it would add a line per request for everyone without a condition. Front
  authentication judges again at every session it opens, so logging a stable state would fill the log with one
  repeated line.

<!-- generated: spec-links — do not edit -->
- **Code**: `UniverseAssignmentService#reassign`
- **Tests**: `UniverseAssignmentConditionTest`
<!-- /generated -->

#### UNI-C10 · saving an Assignment Condition
- **When**: an operator saves a Universe's Assignment Condition
- **If all**:
  - UNI-I1's assign column allows the caller for that Universe
  - the condition passes the validation of `deny` rules: no columns, a judgeable shape, at least one Request
    Attribute slot
  - after normalization its values overlap no other Universe's condition
- **Then**: save it
- **Otherwise**: refuse
- **Also**: saving cannot catch every overlap (conditions mixing `AND` and `OR`), so the runtime judgment of UNI-C9 stays.
- **Why**: an overlap seen at write time beats one that shows up at runtime as "several, not moved".

<!-- generated: spec-links — do not edit -->
- **Code**: `AccessDenial#rejectionOf` · `UniverseAssignmentService#save` · `UniverseScopeGuard#requireAssigner` · `quvi-data/src/main/java/com/daquv/quvi/config/security/SecurityConfig.java`
- **Tests**: `UniverseAssignmentConditionTest`
<!-- /generated -->

#### UNI-C11 · when dissolution is refused
- **Applies to**: a System Admin dissolving a Universe (anyone else is refused, UNI-I1)
- **Evaluation**: first matching row, top to bottom

| # | Condition | dissolve |
|---|---|---|
| 1 | any user is assigned to it | no: refuse, returning those users by name |
| 2 | it is the deployment's default Universe (UNI-I11) | no: refuse |
| 3 | it is the last Universe left | no: refuse |
| 4 | otherwise | yes (UNI-C12) |

- **Also**:
  - row 1 counts assignments only. Traces that *passed through* the Universe (sessions, history) are not
    assignments: conversation records are kept until a deployment's retention period (forever by default, TR-C5), so counting them would make any Universe ever queried
    impossible to dissolve
  - row 1 **does not unassign them for you**, and dissolution moves nobody: when it succeeds, nobody stands there
  - the refusal is judged **in the same transaction that sets the DELETING mark**; once it is set, assignments are
    refused (UNI-I12), so only that window needs closing
- **Why**: unassigning would make those people see other data from their next login, though nobody decided it,
  and on screen it only reads "the data changed". Moving them is the assigner's decision, so dissolution stops.
  With no Universe left, row 1's advice ("assign them to another Universe first") cannot be followed and
  assembly must start over in that deployment. Judged apart from the mark, an assignment in between makes "nobody
  is there" false at commit.

<!-- generated: spec-links — do not edit -->
- **Code**: `UniverseDeletionService#blockedReason` · `UniverseDeletionService#markDeleting`
- **Tests**: `UniverseAssignmentDuringDissolutionTest` · `UniverseTeardownTest`
<!-- /generated -->

#### UNI-C12 · dissolution runs in steps
- **Applies to**: a dissolution UNI-C11 allows
- **Rule**: each step commits and is idempotent, so calling an interrupted dissolution again resumes it:
  1. set the DELETING mark (UNI-I12); the later steps run only after it commits
  2. delete the contents: Semantic Layer Versions (through the existing Version deletion chain, with a separate
     entry point only for the active main) → tests (runs first, then cases) → saved artifacts (reports first,
     then Saved SQL) → Document Queries and their Documents → labels, wiring and Universe settings
  3. delete the anchor (the Universe row itself) and the source bindings **last**
- **Why**: see UNI-I12 for the step commits. A second deletion chain would update only one side when a new child
  table is added. Reversing step 3 turns bindings without an anchor into permanent orphans no lookup finds.

<!-- generated: spec-links — do not edit -->
- **Code**: `SlVersionDeletionService#deleteVersionForTeardown` · `UniverseDeletionService#delete` · `UniverseDeletionService#deleteAnchor` · `UniverseTeardownStep#deletions`
- **Tests**: `UniverseTeardownTest`
<!-- /generated -->

#### UNI-C13 · what dissolution keeps
- **Applies to**: every dissolution
- **Rule**: these stay, by decision, not by omission:
  - **conversation records** (session, Workflow, Node): kept as `trace.md` TR-C5 says (forever by default); the dissolution summary shows
    them as counts that *remain*
  - **chat-axis tables**: annotations of conversations, or tables this axis does not map. A VOC's reporter-side
    record is not one of them: it belongs to the Universe (`voc.md` VOC-I3) and is deleted with its VOC Issue
    (`issue.md` ISS-C9)
  - **the inquiry purpose record** (choices and inquiries, `inquiry_purpose.md` IP-I3) and **Guardrail Events**
    (`mcp_guardrail.md` GR-I8): audit evidence of who looked and what was caught
  - **the sources**: material the Universe wrapped, not its property (§2); another Universe may use the same source
- **Why**: dissolution does not overturn another domain's retention or ownership.

<!-- generated: spec-links — do not edit -->
- **Code**: `DocumentTeardown#deletions` · `UniverseConfigTeardown#deletions` · `UniverseDeletionSummary`
- **Tests**: `UniverseTeardownTest`
<!-- /generated -->

#### UNI-C14 · confirming dissolution
- **Applies to**: every dissolution request
- **Rule**: before running, show the count of each kind of thing to be deleted, together with the counts that
  will remain, and require the Universe's name typed again. The refusal conditions (UNI-C11) are measured with
  the summary, so nobody types a name for a Universe that cannot be dissolved. A dissolution through the operator tools is the
  same confirmation: it shows the summary, and the name is typed by the person who confirms, never
  filled in by the agent (MSF-C16).
- **Why**: the two steps block different things: the summary, pressing without knowing *what* goes; the
  retyped name, pressing without knowing it is *another Universe*. Non-zero remaining counts are normal; hidden,
  the next person reads them as missed deletions and deletes them by hand.

<!-- generated: spec-links — do not edit -->
- **Code**: `UniverseDeletionService#preview` · `UniverseDeletionSummary` · `UniverseTeardownStep#count`
- **Tests**: `EditUniversesHandlerTest` · `McpPersonDecisionTest` · `UniverseTeardownTest`
<!-- /generated -->

#### UNI-C15 · one saved artifact, one coordinate
- **Applies to**: every consumer that runs a saved artifact on someone's behalf (a report's dataset run, the edit preview)
- **Rule**: all use the same resolution.
- **Why**: resolving per consumer shows different numbers for one artifact depending on who opened it, and an
  edit check running on another source lets SQL pass that fails after saving, or worse, passes by reading a
  same-named other table.

<!-- generated: spec-links — do not edit -->
- **Code**: `FederationQueryExecutor#versionOf` · `FederationSqlStreams#stream` · `McpDataEndpointService#rerun` · `ReportDatasetSource#target` · `ReportRefreshTargetResolver#resolve` · `ReportSqlEditService#execute` · `SavedSqlBindingService#resolveExecutionTarget`
- **Tests**: `FederationSqlReportStatementTest` · `McpDataEndpointServiceTest` · `ReportDatasetResolvesInTheReportsUniverseTest` · `ReportStatementReadsTheReportsSemanticLayerTest` · `SavedSqlExecutionTargetTest`
<!-- /generated -->

## 5. Intended asymmetries / exceptions (preventing false positives)

#### UNI-A1 · For the same lack, a saved artifact is refused and a new statement takes the default
- **Applies to**: Saved SQL rerun vs a new statement, with no designated source (UNI-I3)
- **Rule**: a rerun of Saved SQL with no designated source is refused (UNI-C15); a new statement in the same
  situation starts from the default coordinate. One side looks loose in the code; it is intended.
- **Why**: a rerun exists to run *the same query again*, so another source defeats its purpose; a new statement
  has no earlier result to betray.

<!-- generated: spec-links — do not edit -->
- **Code**: `ReportDatasetSource#target` · `SavedSqlBindingService#resolveTarget`
- **Tests**: `SavedSqlExecutionTargetTest`
<!-- /generated -->

#### UNI-A2 · Gold's coordinate stays in a row but is a starting point, not the destination
- **Applies to**: Eval Gold
- **Rule**: Gold is stored, yet does not follow UNI-I3's "refuse without designation" when it reads a semantic table:
  like a new statement it starts from the default coordinate and goes where Semantic Layer resolve sends it (TI-I56).
  A Gold that reads no semantic table and names no source is the exception: in a Universe holding several DB Sources
  it is refused, while the same statement as a new statement starts from the default coordinate (UNI-I3 row 4).
- **Why**: several sources can share one Universe because Semantic Layer resolve picks the destination, so a Gold that
  reads a semantic table needs no designation (ADR
  [rk4p7z](../adr/rk4p7z-gold-runs-where-sl-resolve-sends-it.md)). A Gold that reads none gives resolve nothing to pick
  with, and the first source would be a guess, so the person who writes it names the source (SX-I11, ADR
  [tqdjra](../adr/tqdjra-a-gold-that-reads-no-semantic-table-and-names-no-source-is-refused-on-several-sources.md)).

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalComparisonJudge#executeGold` · `EvalComparisonJudge#resolveDbConnection`
- **Tests**: `ASuggestedGoldThatNamesNoSourceIsRefusedOnSeveralSourcesTest`
<!-- /generated -->

#### UNI-A3 · With no coordinate, query channels do not start and operating channels boot
- **Applies to**: an unresolvable coordinate (UNI-I6, UNI-C8 row 3)
- **Rule**: a query channel does not start the turn. An operating channel boots without a coordinate, and only a
  tool that really needs one refuses, in its own place.
- **Why**: a query has nothing to do without a data source, but most operating work (Semantic Layer editing,
  Document Query upkeep, running tests) never reads one. Blocking at entry would block unrelated work on an unneeded
  premise.

<!-- generated: spec-links — do not edit -->
- **Code**: `DbSourceService#defaultDbSourceForTurn`
- **Tests**: none
<!-- /generated -->

#### UNI-A4 · Assignment by condition does not tell the user when it fails
- **Applies to**: UNI-C9 rows 1–3
- **Rule**: only the operator side learns of it: the Audit Log when several are true, nowhere when none is (UNI-C9).
- **Why**: the person can do nothing (they cannot change their department), and telling them "you should stand in a
  Universe and could not" reveals Universes to someone who must never have seen the list (UNI-I1).

<!-- generated: spec-links — do not edit -->
- **Code**: `McpOAuthAuthenticationStrategy#authenticate` · `UniverseAssignmentService#reassign`
- **Tests**: `McpOAuthExternalTokenAuthenticationTest` · `UniverseAssignmentConditionTest`
<!-- /generated -->

#### UNI-A5 · Assignment requires every source active; coordinate resolution ignores source state
- **Applies to**: UNI-C3 row 4 vs UNI-I3
- **Rule**: assignment checks source activity; resolving a coordinate does not.
- **Why**: the point that actually opens a connection is the last gate, which cannot be bypassed; middle layers
  repeating it copy one rule into many places. And resolution that skipped to *the next live source* would be a
  silent substitution: the answer comes from another source and does not look like a failure.

<!-- generated: spec-links — do not edit -->
- **Code**: `DbSourceService#defaultDbSourceForTurn` · `DbSourceService#getActiveDbSourceByUserId` · `UniverseCrudService#assignInternal`
- **Tests**: `DbSourceServiceInactiveGateTest` · `InactiveConnectionWaistGateTest`
<!-- /generated -->

#### UNI-A6 · A Universe's definition lives on two axes
- **Applies to**: what defines a Universe
- **Rule**: the settings the Semantic Layer reads (Retrieval breadth, Node wiring, evaluation
  criteria, the refusal of statements outside the semantic schema) live in the Universe's Semantic Layer Version; the Assignment Condition, the Semantic Table Owners and
  the bound sources live in the deployment's Resources Version (`resources_version.md`).
- **Why**: the first are values tried on a branch; the second say who stands in this Universe and whose approval
  changes a semantic table, which need a record and a way back, not trials.

<!-- generated: spec-links — do not edit -->
- **Code**: `SlTableOwnerService` · `UniverseAssignmentService#recordCondition` · `VersionItemKind` · `VersionSettingService`
- **Tests**: `VersionSettingsOnVersionAxisTest`
<!-- /generated -->

## 6. Out of scope

- **One source's properties**: dialect, transport, connection coordinates, credentials, activity are
  `db_connection.md`. This domain treats a source only as a *member*.
- **How a question across sources runs**: extraction, load and join are `federation.md`.
- **Which source's physical table a semantic table points at**: the authoring coordinate is `semantic_layer.md`. This
  domain handles the coordinate of *statements*; that one, of *definitions*.
- **Version isolation, branching and merging inside a Universe**: `sl_version.md`.
- **The coordinate when rerunning a saved artifact**: UNI-C15 and ADR 0094. This domain also owns why that rule
  differs from the new-statement rule (UNI-A1).
- **Enforcing the permission boundary a Universe doubles as**: `auth_and_roles.md`.
- **Assignment that moves an external IdP's claims into System Admin or Access Admin**: not provided. UNI-I15 moves
  the place by Request Attribute and IdP role mapping moves other roles; those two are given by people to people
  (AR-I6, AR-I10). Claims moving them would let **whoever can edit the IdP's group membership add administrators of
  this deployment**, possibly someone else inside
  the customer. The bottleneck of naming people one by one is solved by the Signup Code: the operator decides a
  *place*, not a *person*, so one decision covers however many come to it (ADR 0165 §3).
- **What a Document is and how the agent finds it**: `document.md`.

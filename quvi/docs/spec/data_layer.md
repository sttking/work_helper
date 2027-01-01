# Data Layer — Business Intent

> ID prefix: DL
> Related: `../../README.md` §"남의 infra 를 가정하지 않는다" (why the premise pays),
>   ADR `0004` (why vendor-neutral), ADR `0138` (no separate object store; DL-I14's basis)

## 1. Purpose / Why

quvi-data cannot keep everything in one store: **deployed where we do not choose the DBMS**, it cannot
rely on large types that differ per vendor, and treating derived data as canonical widens backup
and recovery for nothing. So storage is **split into three, each with fixed contents.** When the
boundary blurs, deployments break on one DBMS only and nobody can answer "does this need backup?".

## 2. Vocabulary

### Actions

| Action | Meaning |
|---|---|
| apply | Run a changeset against a deployment's schema, in order. |
| install | Apply a whole changelog to an empty database. |
| delete | Remove rows; a parent's descendants go first. |
| place | Choose where a persisted value lives: a column of its owner's table, a table of its own, or the split text store. |
| rematerialize | Rebuild a derived cache from its source. |
| rename | Change an existing identifier's name by changeset. |
| shorten | Cut a computed identifier name to fit the length cap. |
| skip | Treat a row whose value the code does not define as absent on read. |
| store | Keep a value in one place of the canonical store. |
| transfer | Copy chosen data from one deployment's store into another's, through the product's own import or a one-off script. |

### Other terms

- **canonical store**: the commercial relational DBMS the customer designates; canonical product state lives there.
- **split text store**: a relational table holding long prose or JSON as fixed-length pieces with
  sequence numbers, so no vendor-specific large text type is needed.
- **derived cache**: a lookup copy that can be rebuilt at any time from another store's content.
- **changeset**: the declarative unit of schema change.
- **descendant changelog**: a changelog that contains every changeset of another, each with the same effect.

## 3. Invariants

#### DL-I1 · Product state's canonical copy is the relational DBMS
- **Applies to**: all product state
- **Rule**: the canonical store holds it; every other store supports it or derives from it.
- **Why**: the customer's DBA manages and backs up that store. Split across places, nobody can say
  what a complete recovery restores.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### DL-I2 · Queries and schema on the canonical store are vendor-neutral
- **Applies to**: every query to, and schema object of, the canonical store
- **Rule**: depend on no feature, type or syntax only some DBMSs have.
- **Why**: deployments that dictate the DBMS exist, and one vendor dependency bars that whole
  context. Losing entry costs more than neutrality.

<!-- generated: spec-links — do not edit -->
- **Code**: `ContextScopeMigration` · `SlVersionDataCopyService#copyStatement` · `TextStoreRepository`
- **Tests**: `ChangelogApplyIT` · `LiquibaseChangelogTest`
<!-- /generated -->

#### DL-I3 · Schema changes only by changeset, and a changeset changes only schema
- **Applies to**: every schema change and every changeset
- **Rule**: the running application never changes schema. Neither the initial data the product ships
  (prompts, tools, response formats) nor corrections of deployed rows go in a changeset.
- **See**: DL-A2
- **Why**: in air-gap deployments the customer's DBA reviews and applies schema changes, which needs
  declarative units. A data correction in a changeset stays forever, evaluated by every new
  deployment that never had what it fixed.

<!-- generated: spec-links — do not edit -->
- **Code**: `SeedLoader` · `SequenceSyncRunner` · `quvi-data/src/main/resources/db/changelog/v2.15.1/001-expression-join-name-and-sql-in-text-store.xml`
- **Tests**: `LiquibaseChangelogTest`
<!-- /generated -->

#### DL-I15 · A deployed changeset is never changed
- **Applies to**: changesets applied in any deployment
- **Rule**: a fix is a new changeset. A new rule binds changesets from its introduction on, never
  past ones, which cannot be fixed.
  - **Exception**: a deployed changeset that a supported DBMS rejects on an empty database may be
    rewritten in place, only if all hold:
    1. it pins its old checksum as the one accepted value (`validCheckSum`), never "any", so every
       other edit is still refused;
    2. a deployment that already applied it does not run it again, and a new install and an upgraded
       deployment end with the same schema, any deliberate difference being closed by a later
       changeset;
    3. a step added inside a deployed file is a "done already?" guarded step that must run before an
       existing step of that file, which a later version directory cannot do.
- **Why**: a checksum mismatch with the apply record makes the deployment refuse to start. The
  exception exists because a changeset a DBMS rejects stops every new install on it, and a new
  changeset cannot run before the failing one.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-data/src/main/resources/db/changelog/db.changelog-master.xml` · `quvi-data/src/main/resources/db/changelog/v2.1.7/001-fk-cascade-to-no-action.xml`
- **Tests**: none
<!-- /generated -->

#### DL-I16 · A changeset never hides failure
- **Applies to**: every changeset
- **Rule**: repeat-safety comes from preconditions asking "already done?", never from ignoring failure.
- **Why**: a hidden failure leaves a different schema per deployment, found not at apply but in a
  query much later.

<!-- generated: spec-links — do not edit -->
- **Code**: `SlExprNameAndSqlStoreMigration#execute` · `quvi-data/src/main/resources/db/changelog/v2.12.3/001-drop-pipeline-type-junctions.xml`
- **Tests**: `LiquibaseChangelogTest` · `WorkflowNodeIdShrinkResumeChangesetTest`
<!-- /generated -->

#### DL-I18 · A data move goes in a changeset only when a schema step there waits on it
- **When**: deployed rows must change shape
- **If all**:
  - a schema step in the same changeset cannot run until the move is done (it drops the column the move reads, **or**
    adds a constraint the move fills)
- **Then**: on apply, the move runs once per deployment as a custom change in that changeset, ahead of that step
- **Otherwise**: the move runs at startup (DL-A2)
- **See**: DL-I3 · DL-A2 · DL-I19
- **Why**: the application starts only after every changeset is applied, so a move a schema step waits on cannot wait
  for startup. Every other correction stays out of changesets, so a new deployment never evaluates it.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-data/src/main/java/com/daquv/quvi/migration` · `quvi-data/src/main/java/com/daquv/quvi/migration/boot`
- **Tests**: none
<!-- /generated -->

#### DL-I19 · A startup correction is deleted once no supported upgrade can skip it
- **Applies to**: data corrections that run at startup (DL-A2)
- **Rule**: a correction stays while a supported release line predates the version that introduced it. Once the
  oldest supported release line ships it, it is deleted together with the code that exists only for it.
- **See**: DL-A2
- **Why**: every startup correction queries on every startup for good. Once every supported line ships it, a
  deployment upgrading from any of them has already run it. Deleting it earlier leaves a deployment upgrading straight
  from an older supported line with values nothing converts.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-data/src/main/java/com/daquv/quvi/migration/boot`
- **Tests**: none
<!-- /generated -->

#### DL-I21 · A changelog is applied only over a database built by an ancestor of it
- **When**: a deployment's database was built by one changelog and must run another
- **If all**:
  - the other changelog is a descendant of the one that built the database
- **Then**: apply the other changelog to the database
- **Otherwise**: install the other changelog on an empty database and transfer the data worth keeping into it. The other changelog is never applied to the old database, not even with its failing changesets marked as done
- **See**: DL-I15 · DL-I16
- **Why**: a changeset of a changelog that is not a descendant alters tables the other changelog dropped or never made, so it stops at the first such changeset. Marking the failures as done ends in a schema that differs from a fresh install of the same changelog, with every data move among the skipped changesets missing, and nothing reports it (DL-I16). Editing deployed changesets to bridge the two is closed by DL-I15.

<!-- generated: spec-links — do not edit -->
- **Code**: `script/migrate_v30_to_v31/10_transfer_trace.sql`
- **Tests**: none
<!-- /generated -->

#### DL-I22 · One deploy of quring's agent only adds to the schema
- **When**: a changeset changes a table, column, sequence or view that quring's agent already has deployed
- **If any**:
  - it drops or renames it
  - it narrows it: its type or length, a uniqueness or a reference it did not have, a default taken away
  - it requires a value the version before does not write: NOT NULL without a default
- **Then**: apply it in a later deploy, after the version that stopped using the old shape is deployed, once no running
  version **and** no version a deploy may roll back to uses it. The changeset states that ground
- **Otherwise**: apply it in the same deploy as the version that uses it. A new column can be empty or has a default,
  because the version before does not write it
- **See**: DL-I15 · DL-I18 (a move and its drop are two deploys here) · DL-I21
- **Why**: the new version changes the schema when it starts, while the old one still serves and finishes its turns on the
  same database, and a rollback puts the old one back on the changed schema. The old one checks its columns when it
  starts, so a missing one keeps it from starting: the rollback fails just when it is needed. A rename in place is a drop
  to the old version. Two steps cost one more deploy; one step costs the running turns.

<!-- generated: spec-links — do not edit -->
- **Code**: `script/check_schema_overlap.py` · `script/schema_overlap_boot.sh`
- **Tests**: none
<!-- /generated -->

#### DL-I23 · A stored value a version does not know breaks nothing and opens nothing
- **When**: quring's agent reads a coded value it does not know, stored by a newer version: while a deploy drains, or after
  a rollback
- **Rule**: it reads that value as `UNREAD` and every other row as usual. `UNREAD` gives no right, starts nothing, and where
  it narrows something it closes what it names. It is never stored, and a write that would replace a set holding one is
  refused until the deploy is over.
- **Also**: a change that adds a stored value states why the version before may read it as `UNREAD`. If it may not, this
  deploy only reads the value (`@ReadFirst`; storing it is refused) and the next one stores it.
- **Not only enum columns**: the same holds for a code kept in a text column (`@StoredCodes`: the values stored and what an
  unknown one means), an enum kept by name in text or JSON (`@StoredEnum`, read with `StoredValues`), and a JSON object that is
  stored or sent between two instances (read with `JsonMappers.STORED`: a field it does not know is dropped).
- **See**: DL-I22 · DL-V2 (a value leaving a set) · PID-I31
- **Why**: an unknown value used to fail the whole read, so one new row broke every turn on the old version. The schema is
  the same, so no start-up check sees it. Ignoring the row instead would lift a restriction the newer version set. What
  `UNREAD` means for a new value only its author can say, so the merge waits for it.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/storedvalue/StoredEnumType.java` · `quvi-agent/src/main/java/com/daquv/quviagent/storedvalue/StoredEnums.java` · `script/check_schema_overlap.py`
- **Tests**: none
<!-- /generated -->

#### DL-I24 · A version that is changing the schema is not killed
- **When**: a new version of quring's agent is starting and has changesets to apply
- **Rule**: who starts it waits until it is ready or has stopped by itself, and does not kill it at a time limit. If it was
  killed, the changelog's lock is released by hand once no process is applying changesets, before a new version starts.
- **See**: DL-I16 · DL-I22
- **Why**: a killed process leaves the lock behind. The version already running is not touched, and one with no changeset
  left to apply still starts, so nothing looks wrong until the next version with a changeset waits for the lock and
  fails to start.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/resources/application.yml`
- **Tests**: none
<!-- /generated -->

#### DL-I4 · What one changeset cannot express across dialects, the application carries
- **When**: a schema change is planned
- **If all**:
  - its dialect differences cannot be expressed in a single changeset
- **Then**: apply no changeset for it; the application carries the change
- **Otherwise**: apply one changeset, the same for every DBMS
- **See**: DL-V1 · DL-V2 · DL-N4 · DL-A3 (exception)
- **Why**: per-DBMS changesets make what was applied where untraceable, and silently multiply
  unverified combinations.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-data/src/main/resources/db/changelog/v2.13.4/001-drop-enum-check-constraints.xml`
- **Tests**: none
<!-- /generated -->

#### DL-I25 · No server rewrites a time quring's agent stored
- **Applies to**: every table of quring's agent
- **Rule**: a stored time changes only when a statement names its column. A table whose first time column is NOT NULL
  declares that column with `${quring.timestamp.fraction}`, never a bare `TIMESTAMP`
- **See**: DL-I2 · DL-A3 (exception) · MDV-C5
- **Why**: MariaDB before 10.10, and any MariaDB or MySQL with `explicit_defaults_for_timestamp` off, adds
  `ON UPDATE CURRENT_TIMESTAMP` to a table's first bare `TIMESTAMP NOT NULL`: renaming a conversation moves its start, and
  adding tokens moves the hour they are counted in. The tables made before this rule are repaired by v1.1.21, since
  their changesets are deployed (DL-I15).

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/resources/db/changelog/v1.1.21/001-times-keep-what-was-written.xml`
- **Tests**: none
<!-- /generated -->

#### DL-I26 · How quring's stored times are written is marked in the database, and the JVM time zone changes none
- **Applies to**: every time quring's agent stores through its entities
- **Rule**:
  - a time is a `LocalDateTime` on the UTC wall clock in the application, and the mark in `quring_deployment_setting`
    (`storedTime.basis`) decides its text in the database. `utc`: the same text. `jvm:<zone>`: the text a version before the
    mark wrote on a JVM in that zone, `Asia/Seoul` nine hours early.
  - a database quring never used is marked `utc` at its first start. One an earlier version used is marked with the zone
    that version ran in, and what is written stays the text that version writes, so the two run side by side.
  - the mark is made once and read at every start; changing the JVM's zone moves no stored time.
  - columns on quvi-data's wall clock (PID-A1) and columns the database's own clock fills do not follow the mark.
  - the zone of an unmarked, used database is the one the operator names (`QUVI_AGENT_STORED_TIME_FORMER_ZONE`), else the
    JVM's. With none named, logins stored there that point to another zone than the JVM's stop the start, which says the
    offset they point to; no login to compare is no contradiction.
- **Also**: a mark this version does not know, and a named zone against the mark, stop the start too. A version before the
  mark must not run on a database marked `utc`: it would read and write nine hours off.
- **See**: DL-I22 · DL-I25 · DL-I27 · PID-A1
- **Why**: Hibernate turned these times into text through the JVM's zone, so changing a deployment's `TZ` moved every time
  stored before it by the difference, tokens' ends and triggers' next runs included. Guessing the zone would write the
  same mistake into the mark for good. Moving old databases to `utc` is a step of its own (DL-I27, ADR t4m8zc).

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/storedtime/FormerZoneEvidence.java` · `quvi-agent/src/main/java/com/daquv/quviagent/storedtime/StoredTimeJavaType.java` · `quvi-agent/src/main/java/com/daquv/quviagent/storedtime/StoredTimeMark.java`
- **Tests**: none
<!-- /generated -->

#### DL-I27 · Stored times move to UTC all at once, by a System Admin, on the only instance
- **Applies to**: a database of quring's agent marked `jvm:<zone>` (DL-I26); op `run` and op `restore` of the setting area
  `stored-times`
- **Rule**:
  - `run` moves every column that follows the mark by the zone's offset and marks the database `utc`, in one transaction.
    `restore` moves them back to the mark they came from. The application reads every time as it did before.
  - what follows the mark is read from the entities, so a new column takes part by itself. Columns on quvi-data's wall clock and
    on the database's own clock stay as they are.
  - it runs only while no other instance is alive. A start reads the mark and records itself alive in one transaction that
    waits for a move. An instance that was not counted for a while (its record gone or late) reads the mark again before it
    counts as alive, and ends when the mark is another one.
  - this server's database work is held while it runs, for as long as the person gives, ten minutes at most; past it everything
    is put back, which takes time of its own. Before the work goes on, moved or put back, the instance records itself alive,
    so no sweep takes its turns for those of a dead one.
  - a running turn waits and goes on. What has a time limit of its own (a tool call, a confirmation, a person's browser) may
    reach it while waiting.
  - each table's row count and each column's count, least and greatest value are compared before and after. A difference
    puts everything back.
  - whatever stops it halfway leaves the mark and every time as they were. When the database cannot be told to undo, the
    connection is cut, never committed and never closed with the work open on it (some databases commit on close).
  - it refuses, and the server runs on as before, when the zone is not certain: neither named by the operator nor shown by a
    login stored before the mark, contradicted by one, or a zone whose offset changes within the year.
- **Also**: a move needs a database backup first. The person says so; the server does not check. Nothing moves by itself, not
  at a start and not with a release.
- **See**: DL-I26 · DL-I25
- **Why**: a value moved twice, or a column left behind, cannot be told from a right one afterwards. The mark changing with the
  values is what makes the move happen once (ADR t4m8zc).

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/areas/settings/StoredTimesArea.java` · `quvi-agent/src/main/java/com/daquv/quviagent/storedtime/DatabaseClock.java` · `quvi-agent/src/main/java/com/daquv/quviagent/storedtime/StoredTimeMove.java`
- **Tests**: none
<!-- /generated -->

#### DL-I28 · A quvi-data version that cannot run beside the one before it is listed
- **Applies to**: quvi-data's changesets and its conversions at start-up
- **Rule**:
  - a changeset that removes, renames or narrows something the version before still uses makes the two versions unable to
    overlap. Split it: this version adds the new and copies, a later one removes the old when no running version uses it.
    The removal then says in its changeSet why it is safe (`schema-overlap`).
  - what is not split is listed in `quvi-data/schema-stops.txt`, one line per version directory. The image carries the file. A
    deployment that replaces one instance after another compares it with the running image's, and stops both when a name is
    in only one of them, a rollback included.
  - a conversion at start-up that rewrites a stored value into one the version before cannot read is listed by hand
    (`data-<slug>`): the check reads changesets only.
- **See**: DEP-D27 · DL-I15
- **Why**: a deployment has to know before it starts that it will close the service, and the changesets are read by nobody then.
  5 of the 13 versions before this rule could not overlap, and each could have been split.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-data/schema-stops.txt` · `script/check_schema_overlap.py`
- **Tests**: none
<!-- /generated -->

#### DL-V1 · A value set carries no CHECK constraint
- **Applies to**: columns whose allowed values are an enum
- **Rule**: the application's enum holds the allowed values; no CHECK in the schema.
- **Why**: a CHECK is one statement at first, but each added value means dropping and re-adding it,
  and asking "is it there?" differs per DBMS, so every later change splits. Some DBMS editions never
  enforce it. Enums grow normally, so a CHECK would break DL-I4 each time.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-data/src/main/resources/db/changelog/v2.13.4/001-drop-enum-check-constraints.xml`
- **Tests**: `NoCheckConstraintTest`
<!-- /generated -->

#### DL-V2 · A value leaving a code-defined set is the application's too
- **Applies to**: removing or changing a value of a code-defined set held by deployed rows
- **Scope**: decide: every such column, enum columns included / only name columns such as node names
- **If all**:
  - the column reads a value the code does not define as absent (node names do, PL-I12)
- **Then**: skip rows holding it; the value leaves through the code alone
- **Otherwise**: the column throws on an unknown value: removing or changing one needs a changeset
  moving deployed rows, which misses installs laid without changelog history and rolling deployments
- **Why**: a read that throws stops every startup passing through it (ADR 83buhx).

<!-- generated: spec-links — do not edit -->
- **Code**: `NodeType#byStoredName` · `NodeTypeConverter` · `ToolMain#status`
- **Tests**: `DecisionExampleVersionMigrationTest` · `RetiredEnumStringsAreMigratedTest` · `UnknownStoredNodeNameIsSkippedTest`
<!-- /generated -->

#### DL-I5 · The application alone owns referential integrity and cascading delete
- **Applies to**: every parent–child relation in the canonical store
- **Rule**:
  - nothing relies on the canonical store's constraint features
  - the parent's delete path deletes descendants itself, grandchild → child → parent, split text
    pieces included; inserting a child, the application checks the parent exists
  - a DB FK only catches order violations and never deletes: its delete rule is always NO ACTION,
    and **behaviour is the same with FKs off**
- **Why**: those features behave and fail differently per DBMS (DL-I2). Split ownership splits who
  deleted: a DB cascade bypasses the application's delete guards. Some customers (banks) forbid DB
  FKs by DDL standard.

<!-- generated: spec-links — do not edit -->
- **Code**: `EvalRunResultRepository` · `SavedSqlService#delete` · `quvi-data/src/main/resources/db/changelog/v2.1.7/001-fk-cascade-to-no-action.xml`
- **Tests**: `ChangelogApplyIT` · `LiquibaseChangelogTest` · `Nl2sqlStreamingResultStorageTest` · `ReportAutoRefreshRunStateTest` · `ReportRegistryRowsLeaveWithTheirOwnerTest` · `SavedSqlDeleteClearsReportReferenceTest` · `SlTableOwnerBindingTest` · `UniverseTeardownTest` · `WorkflowPurgeReapsSupportCallLinkTest`
<!-- /generated -->

#### DL-I17 · The schema is complete whatever features are on
- **Applies to**: every feature's tables
- **Rule**: a feature flag turns behaviour off; it never removes tables.
- **Why**: startup schema validation checks every entity regardless of flags, so an "unused" feature's
  tables left out of hand-picked air-gap DDL show not at DBA apply but as a startup failure.
  Conditional entities would need split persistence units, costing more than they gain.

<!-- generated: spec-links — do not edit -->
- **Code**: `QuviApplication`
- **Tests**: `EntityScanIsUnconditionalTest` · `EntitySchemaCoherenceTest`
<!-- /generated -->

#### DL-I6 · Long text lives in a split text store
- **Applies to**: long prose and JSON
- **Rule**: never map it to a vendor-specific large text or JSON type. There are three split text
  stores, all split by bytes as `VARCHAR(4000) × seq` by one shared splitting rule: `quvi_text_store`
  for long text on entities, `quvi_nl2sql_result_row` for NL2SQL result rows, and
  `quvi_chat_text_store` for the browser channel's long text (chat messages, VoC).
- **See**: DL-I20 (what goes into `quvi_text_store`)
- **Why**: those types differ per vendor in name, size limit and collation (DL-I2). Result rows are
  bulky, written in volume and removed by retention cleanup; sharing a table with definition bodies would
  make one side's load the other's response time. The browser channel's records must be removable
  as a whole, and mixing its pieces into `quvi_text_store` would erase that boundary.

<!-- generated: spec-links — do not edit -->
- **Code**: `ChatTextStoreService#write` · `Nl2sqlResultRowStore` · `TextStoreService`
- **Tests**: `TextStoreServiceTest`
<!-- /generated -->

#### DL-I7 · A split text store holds text only
- **Applies to**: content written to a split text store
- **Rule**: binary is never encoded into it.
- **Why**: encoded binary grows the canonical store unpredictably, and read cost multiplies by piece
  count. Binary has no permanent home anyway (DL-I14).

<!-- generated: spec-links — do not edit -->
- **Code**: `GenerationRequestFormatter` · `TextStoreService`
- **Tests**: `GenerationRequestFormatterTest` · `ReportRowsHoldNoBinaryTest` · `ResultPageHoldsNoBinaryTest` · `ResultRowsHoldNoBinaryTest`
<!-- /generated -->

#### DL-I20 · `quvi_text_store` holds long text; small values and coordination state have a schema of their own
- **Applies to**: a value a feature persists for an entity, and the choice of where it lives
- **Evaluation**: first matching row, top to bottom

| # | Condition | place |
|---|---|---|
| 1 | concurrent writers must end with exactly one winner (a claim, a single-use mark, a lease, a mutual exclusion) | a table of its own, whose key decides the winner in one statement; a mark that belongs to one existing row is a column of that row, flipped by one conditional update |
| 2 | it expires or carries a heartbeat, or is swept or counted across owners (a lease, a live-instance count, an expiry sweep) | a table of its own |
| 3 | it belongs to one existing row and fits one column: a single value, a short fixed set of values, or a short list that grows by slot (kept as JSON text within the column's size), and a default applies when it is absent | a column of that row's table; looking it up by another key is an index on that column |
| 4 | its size can exceed one column, or it grows with use without bound (bodies, histories, lists of entries, a settings document made of such lists) | `quvi_text_store` |
| 5 | otherwise | a column or a table of its own |

- **See**: DL-I6 · DL-I7
- **Why**: `quvi_text_store` writes a value by replacing all of its pieces, so it cannot pick a winner between
  writers, and it gives the schema nothing to type, default, constrain or index. A flag, a lease or a marker placed
  there costs a delete and an insert per write, hides what the product stores from the schema the customer's DBA
  reviews (DL-I3), and turns the store into a catch-all. A column or a table of its own states the type and the
  default, lets one statement decide a race, and leaves with its owner row or its own retention.

<!-- generated: spec-links — do not edit -->
- **Code**: `AnswerBranchPointer` · `DbSource` · `McpBranchPointer` · `McpOAuthGrant` · `ProspectorWatermark` · `QuviBotBranchPointer` · `ReportRowsMark` · `RewriteProposalClaim` · `SemanticTable` · `SupportCallLink` · `TextStoreEntityType` · `UniverseConfig` · `UniverseSource` · `User` · `Workflow`
- **Tests**: `AccessNoticesFitTheirColumnTest` · `AllowedMailDomainsFitTheirColumnTest` · `AttributeMappingFitsItsColumnTest` · `ChatScreenTextFitsItsColumnTest` · `DataEndpointToolNameHasOneWinnerTest` · `DeploymentSecretsTest` · `InquiryPurposeListFitsItsColumnTest` · `ReportDeleteRemovesAutoRefreshRowTest` · `ReportDraftClaimHasOneWinnerTest` · `ReportRegistryRowsLeaveWithTheirOwnerTest` · `SuggestionTurnTableMigrationTest` · `TextStorePlacementTest` · `UtteranceHarvestScheduleFitsItsColumnTest`
<!-- /generated -->

#### DL-I10 · A derived cache is not backed up and can always be rematerialized
- **Applies to**: every derived cache
- **Rule**: it can be rebuilt from its source; no state lives only there.
- **Why**: one that cannot be rebuilt is a second canonical copy, breaking DL-I1. A narrow backup
  scope keeps recovery answerable.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### DL-I13 · Exactly one application connects to the canonical store
- **Applies to**: every entry layer reaching product state
- **Rule**: other layers reach it only through that application's surfaces, with no connection,
  data-model copy or changesets of their own.
- **Why**: with two connectors the schema becomes a contract nobody designed: a column rename breaks
  the other application, caught by neither compile nor tests but at startup or query time. The
  neutrality duty (DL-I2, DL-I4) is duplicated, so one side's lapse shows on some vendor only. With
  two schema changers (DL-I3), nothing records who owns which table.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### DL-I14 · Binary is not persisted
- **Applies to**: binary content, in any store
- **Rule**: the product has no permanent place for binary, in the canonical store or elsewhere. A file
  uploaded in a conversation stays in the receiving instance's local scratch for the session, then goes. Two exceptions lie in the
  conversations' workspace volume, not in a database: a file a person sent to people in a room, as long as its message is
  kept (MSG-I2), and the deployment's logo and favicon (QRG-I7), until they are replaced or cleared.
- **Why**: an object store paid off while binary had to be kept, as binary in a relational DB brings
  only bloat, pointless backup weight and no relational benefit. With prose alone that flips: the
  split text store exists, is vendor-neutral, backup is one DB dump, and **air-gap deployments need
  no shared storage.** One more store splits deployments into shapes with and without it, and a
  feature behaves differently per deployment. A file sent to a person is read by someone else, later;
  it stands on the volume every deployment with a workspace already has, so it adds no store.

<!-- generated: spec-links — do not edit -->
- **Code**: `SessionWorkspaceService`
- **Tests**: none
<!-- /generated -->

## 4. Identifier names

#### DL-N1 · Derived identifier names are computed from table and column names alone
- **Applies to**: names of indexes, FKs, UNIQUE constraints, PKs and sequences
- **Rule**: `{prefix}_{table}_{column}`:
  - prefix: `seq_` · `pk_` · `fk_` · `uq_` · `idx_`
  - table: the full name with `quvi_`, never omitted or abbreviated
  - column: every column the object covers, joined by `_` in decide: the object's order / the
    table's definition order, suffixes (`_id`, `_at`) kept. `seq_` and `pk_` have none (one per table)
  - no hand-picked summaries (`_conn`) or initials (`idx_qacm_ref`)
  - table and entity names are outside it; it binds derived identifiers only
- **Why**: a name not computed is a custom, not a rule; nothing enforces a custom, so it diverges.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-data/src/main/resources/db/changelog` · `quvi-data/src/main/resources/db/changelog/v2.16.5/001-create-quvi-issue.xml`
- **Tests**: `IdentifierNamingConventionTest`
<!-- /generated -->

#### DL-N2 · The length cap is 63 characters
- **When**: a derived identifier name is computed
- **If all**:
  - it exceeds 63 characters
- **Then**: shorten the column part to one word for the object's purpose; never the table name
- **Otherwise**: keep it. An existing name is never renamed only for being long.
- **Why**: 63 is PostgreSQL's limit, the tightest supported. 30 is Oracle 11g/12.1's, not the target (19c).

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-data/src/main/resources/db/changelog`
- **Tests**: `IdentifierNamingConventionTest`
<!-- /generated -->

#### DL-N3 · Older names are repaid one domain at a time
- **Applies to**: identifiers older than DL-N1
- **Rule**: DL-N1 binds changesets from its introduction on (DL-I15). Older names are renamed by one
  rename changeset per domain, never all at once.
- **Why**: when a name-based migration partly fails, its precondition skips silently, leaving only
  that deployment on old names.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-data/src/main/resources/db/changelog/v2.11.4/001-rename-sql-novelty-to-gold-candidate.xml` · `quvi-data/src/main/resources/db/changelog/v2.12.0/004-rename-ek-identifiers.xml` · `quvi-data/src/main/resources/db/changelog/v3.4.2/001-rename-eval-case.xml` · `quvi-data/src/main/resources/db/changelog/v3.4.2/002-rename-eval-run.xml` · `quvi-data/src/main/resources/db/changelog/v3.4.2/003-rename-eval-settings.xml` · `quvi-data/src/main/resources/db/changelog/v3.4.2/004-rename-quvibot-session-eval-run-count.xml`
- **Tests**: none
<!-- /generated -->

#### DL-N4 · Renaming a table does not rename its sequence
- **Applies to**: a renamed table's sequence
- **Rule**: the entity keeps the old sequence name. A sequence named apart from its table is this
  exception, not a DL-N1 violation.
- **Why**: sequence rename syntax differs per DBMS (`ALTER SEQUENCE … RENAME` / `RENAME … TO`; else
  drop and create, which resets the value), so it cannot be one changeset (DL-I4).

<!-- generated: spec-links — do not edit -->
- **Code**: `AgentCustomContext` · `quvi-data/src/main/resources/db/changelog/v2.7.9/001-rename-agent-context-to-agent-custom-context.xml`
- **Tests**: none
<!-- /generated -->

#### DL-N5 · Only a stateless child is deleted and recreated wholesale
- **Applies to**: a parent edit that rewrites its child rows
- **Rule**: it deletes and recreates them only if they have no state of their own (no `updated_at`,
  no status) and nothing refers to them; otherwise it keeps the surviving rows.
- **Why**: recreating a row loses its state and orphans what refers to it. A table's name does not
  say which kind it is.

<!-- generated: spec-links — do not edit -->
- **Code**: `ColumnLabelCandidate` · `EvalCaseToolLimit` · `EvalCrudService#replaceToolLimits` · `SemanticColumn`
- **Tests**: `CodeMappingPortabilityTest` · `CodeMappingVersionAxisTest`
<!-- /generated -->

## 5. Contracts

#### DL-C1 · Writing and reading a long text
- **Applies to**: callers of a split text store
- **Rule**: a writer names only target, slot and text; piece count and sequence numbers are the
  store's, unseen by the caller. A reader gets the whole joined text, never part.
- **Why**: the split exists only to avoid vendor types (DL-I6); it is not part of the content.

<!-- generated: spec-links — do not edit -->
- **Code**: `ChatTextStoreService` · `Nl2sqlResultRowStore` · `TextStoreService`
- **Tests**: `TextStoreServiceTest`
<!-- /generated -->

#### DL-C2 · Deleting a target deletes its text pieces
- **Applies to**: deleting any target with long text
- **Rule**: its pieces go with it; no orphan piece is left.
- **See**: DL-I5
- **Why**: an orphan piece is canonical-store state with no owner.

<!-- generated: spec-links — do not edit -->
- **Code**: `DocumentTeardown` · `McpDataEndpointStore` · `TextStoreService#deleteByEntity` · `UniverseConfigTeardown` · `UniverseDeletionService` · `UserDeletionParticipant`
- **Tests**: `QuviUserDeletionPurgeIntegrationTest` · `RetiredDriftIgnorePurgeTest` · `RetiredTextStoreKindPurgeTest` · `UserDeletionPersonalDataTest`
<!-- /generated -->

#### DL-C3 · Losing a derived cache
- **Applies to**: a lost derived cache
- **Rule**: it is rematerialized from its source. Queries may fail meanwhile; the canonical copy is unaffected.
- **Why**: it holds nothing its source lacks (DL-I10).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

## 6. Intended asymmetries / exceptions (false-positive prevention)

#### DL-A2 · One-time data corrections at startup exist
- **Applies to**: corrections that change data's shape
- **Rule**: they are not schema changes, so not changesets. DL-I3 binds *schema*; this is no violation. A rename that
  reaches stored values (keys inside text store records, open PR entry keys) converts them this way
  too: once, at startup, behind a done marker, while the schema half of the rename is a changeset. The code after the
  conversion knows only the new values. Screen message bodies are not among them: core keeps them as given (CV-I8), so
  the screen reads their old keys as well. Nor are Audit Log lines: they are append-only (AU-I1), so a search reads
  their old Target text as well.
- **See**: DL-I18 · DL-I19
- **Why**: DL-I3 keeps corrections out of changesets, not out of startup. Some stored values are sealed with the at-rest
  key, which only the application can open.

<!-- generated: spec-links — do not edit -->
- **Code**: `CustomContextScopeMigration` · `SemanticTableStoredKeyMigration` · `SlTextStoreVersionKeyMigration` · `UnstructuredDesignationToDocumentQueryMigration` · `quvi-data/src/main/java/com/daquv/quvi/migration/boot`
- **Tests**: `AnalysisEvidenceTagTableMigrationTest` · `AnalysisIntentTwoWayMigrationTest` · `AnnouncementItemsMigrationTest` · `AnswerBranchPointerTableMigrationTest` · `ChatMessageRetractionColumnsMigrationTest` · `ChatScreenTextColumnsMigrationTest` · `CustomContextPlacementColumnsMigrationTest` · `DataEndpointColumnsMigrationTest` · `DataEndpointToolMigrationTest` · `DecisionRunFingerprintColumnMigrationTest` · `DecisionServedColumnsMigrationTest` · `DeploymentSettingsColumnsMigrationTest` · `DiffCategoryValueMigrationTest` · `DriftWatchSettingColumnsMigrationTest` · `EvalCaseOwnedColumnsMigrationTest` · `EvalCaseTurn0ColumnsMigrationTest` · `EvalRunResultMatchedGoldMigrationTest` · `EvalRunResultOwnedColumnsMigrationTest` · `EvalRunSettingsVersionColumnMigrationTest` · `EvalRunStartedOnColumnsMigrationTest` · `EvalStoredValuesMigrationTest` · `ExpressionReferenceableColumnMigrationTest` · `GenerationInputColumnsMigrationTest` · `McpBranchPointerTableMigrationTest` · `McpEventSubscriptionTableMigrationTest` · `Nl2sqlResultOwnedColumnsMigrationTest` · `NotificationLedgerTableMigrationTest` · `ProspectorOverlayColumnMigrationTest` · `ProspectorSettingColumnsMigrationTest` · `ProspectorWatermarkTableMigrationTest` · `QueryGuardRunTextStoreKindMigrationTest` · `QuviBotBranchPointerTableMigrationTest` · `QuviBotSessionStateTableMigrationTest` · `ReadCursorColumnsMigrationTest` · `ReportAccessNoticesColumnMigrationTest` · `ReportAgentSaveAndShareTablesMigrationTest` · `ReportAutoRefreshTableMigrationTest` · `ReportRowsMarkTableMigrationTest` · `ReportSlotTablesMigrationTest` · `ReportSnapshotWrittenColumnMigrationTest` · `SavedSqlOwnedColumnsMigrationTest` · `SeedBootStampColumnMigrationTest` · `SessionChannelColumnMigrationTest` · `SessionTriggerValuesMigrationTest` · `SettingColumnsMigrationTest` · `SlBranchWriterTableMigrationTest` · `SuggestionApplyingMarkPurgeTest` · `SupportCallLinkTableMigrationTest` · `TextStoreOwnedColumnsMigrationTest` · `TurnRecordRowsMigrationTest` · `UnverifiedColumnMigrationTest` · `UtteranceDrawSettingsColumnsMigrationTest` · `UtteranceHarvestTimesMigrationTest` · `VersionItemLatestTableMigrationTest` · `VersionSettingColumnMigrationTest` · `WorkflowAnalysisIntentColumnMigrationTest` · `WorkflowAnswerColumnsMigrationTest` · `WorkflowOwnedColumnsMigrationTest` · `WorkflowRecordColumnsMigrationTest` · `WorkflowResumeColumnsMigrationTest` · `WorkflowRetractionColumnsMigrationTest` · `WorkflowStartedByAskDataColumnMigrationTest` · `WorkflowStarterRatingColumnMigrationTest` · `WorkflowUserStoppedColumnMigrationTest`
<!-- /generated -->

#### DL-A3 · Changeset splits per DBMS are limited to what a statement itself does differently
- **Applies to**: the v2.13.4 CHECK cleanup, earlier versions' `dbms=` branches, and any primary key or
  constraint rename or column re-type whose statement differs per DBMS — so far the v2.17.5 Document PK rename,
  the v2.18.1 workflow/node id shrink with its v2.18.5 resume steps, the v2.19.0 semantic table and column rename
  and the v2.19.6 PK rename
- **Rule**: an intended exception to DL-I4. The earlier `dbms=` branches are traces of the same case
  and stay as they are, being deployed (DL-I15). The later branches are the same kind
  of trace: the statement the changeset must run behaves differently per DBMS (`RENAME CONSTRAINT`
  exists only on some, and MSSQL renames a constraint with `sp_rename`; `ALTER COLUMN` keeps NOT NULL on Oracle and
  clears it on MSSQL; a MySQL column rename drops NOT NULL), so the
  difference is not a schema difference the application could carry. A resume step of such a changeset
  splits for the reason its parent does. A new split needs that same reason, never convenience, so it
  needs no entry in the list above.
- **Why**: the old CHECKs were made ignoring failure, so only some deployments have them, and asking
  whether one exists differs per DBMS, so "drop if present" could not be one statement. Once one
  split removed them all, value sets change without schema change (DL-V1), so no value-set split
  recurs. A column re-type or a constraint rename changes the schema itself, so the application
  cannot carry it and one changeset cannot state it for every DBMS.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-data/src/main/resources/db/changelog/db.changelog-master.xml` · `quvi-data/src/main/resources/db/changelog/v2.13.4/001-drop-enum-check-constraints.xml` · `quvi-data/src/main/resources/db/changelog/v2.18.5/001-resume-workflow-node-id-shrink.xml` · `quvi-data/src/main/resources/db/changelog/v2.19.0/001-rename-semantic-table-identifiers.xml` · `quvi-data/src/main/resources/db/changelog/v2.19.6/001-rename-pk-yaja-pool-generation.xml`
- **Tests**: none
<!-- /generated -->

## 7. Out of scope

- **Secrets at rest**: `secret_at_rest.md`.
- **Verifying neutrality before deployment**: `multidialect_db_verification.md`. This spec says only what must be neutral.
- **The customer's analyzed DB**: this spec covers only the product's own stores. Nothing is created
  in the analyzed DB; that contract is `nl2sql_runtime.md`'s.
- **The initial data the product ships (prompts, tools, response formats)**: its contents, divergence
  from a deployment's values, and why it is no schema change are `context.md`'s; this spec says only that it is not.

## Appendix

### Open questions

- **DL-V2 — must every column of a code-defined set read unknown values as absent?** "Every": a
  throwing enum column is drift. "Name columns only": enum columns may throw and take Otherwise.
  Today node names are skipped and enum-mapped columns throw.
- **DL-N1 — whose order joins the column part?** The object's (index or constraint) or the table's
  definition order; "정의 순서대로" reads either way.

# DB Source — Business Intent

> ID prefix: DB
> Related: `../../README.md` "남의 인프라를 가정하지 않는다" (why this premise pays; the product philosophy's canon) ·
>   [`proxy.md`](proxy.md) (wire contract and type vocabulary of delegated transport) ·
>   [`secret_at_rest.md`](secret_at_rest.md) (credential storage) ·
>   [`multidialect_db_verification.md`](multidialect_db_verification.md) (the DBMS quvi-data *itself* runs on, another axis) ·
>   [`document.md`](document.md) (prose in the customer DB, reached by a Document Query on a DB Source) · [`federation.md`](federation.md) (joins across DB Sources) ·
>   [`universe.md`](universe.md) (the Universe that wraps DB Sources, the unit users actually stand in)

## 1. Purpose / Why

quvi-data connects to the customer's data sources and queries them. Which DBMS a data source is and by what path SQL
reaches it are the customer's choice, not ours. This domain owns "which data source, in which SQL dialect, by which
path" as one registration unit. The goal is every SQL dialect; the realistic reach is the dialects the SQL parser
knows. **A dialect we have the means to verify is prepared before anyone asks** (DB-I3). So this spec yields not a
support list but **what is reachable now, and when and how unreachability shows**.

## 2. Vocabulary

### States

| State | Meaning |
|---|---|
| direct | Transport value: quvi-data connects itself, by driver or SDK. |
| delegated | Transport value (`PROXY`): quvi-data hands SQL to a gateway the customer runs. It names every path where quvi-data does not connect itself, not one "HTTP gateway" implementation. |
| active | The DB Source serves assignments, queries and automatic runs. An empty state value reads as active (DB-I6). |
| inactive | An operator decided the data source is no longer used (DB-I6, DB-I7). |
| reachable | Of a (dialect, transport) pair: queries can actually go out over it. |
| proven | Of a dialect: it has run in a real customer deployment. Not the same as reachable: some reachable dialects are not proven. |

### Actions

| Action | Meaning |
|---|---|
| register | Save a new DB Source (DB-C1). |
| edit | Save changes to an existing DB Source (DB-C2). |
| reject | Fail a register or edit explicitly, never by silently ignoring; nothing is saved. |
| warn | Save, and leave a warning to the operator. |
| deactivate | Set a DB Source inactive. |
| activate | Set an inactive DB Source active again. |
| invalidate | Discard a DB Source's execution paths so that later executions build new ones from current connection info. |
| refuse | Decline an assignment, a query or an execution; nothing runs. |
| diagnose | Test whether a DB Source's connection info actually connects. |
| show | Display a DB Source as its connection line (DB-I9). |
| qualify | Put a schema in front of a table name the query leaves unqualified. |

### Other terms

- **DB Source**: the registration unit of one customer data source. It holds dialect, transport, connection
  coordinates, credentials and default schema together.
- **dialect**: the data source's SQL grammar, which quvi-data writes SQL in; over delegated transport it is also the
  customer side's routing hint for picking a backend (PX-A9). ⚠️ It is **another axis** from the
  same-named term for the DBMS quvi-data *itself* runs on: the two are set independently (a customer DB on Oracle while
  quvi-data runs on PostgreSQL is normal), and that one belongs to `multidialect_db_verification.md`.
- **transport**: where SQL is sent: direct **or** delegated, nothing else. Orthogonal to dialect. Every path that
  direct cannot take falls into delegated.
- **identity fields**: the fixed set of slots that say which data source this is (network address, port, database
  name, credentials, …) (DB-I4).
- **execution path**: a reusable connection, holding the connection info it was built from.
- **default mapping**: which data source a user's query goes to. A user does not choose a DB Source; they reach it
  through the Universe that wraps it (UNI-I1), and when that Universe holds several data sources, each statement can
  go to a different one.

## 3. Invariants

#### DB-I1 · A dialect being selectable does not mean queries go out in it
- **Applies to**: direct reachability of a dialect
- **If all**:
  - the dialect's driver is shipped in the deployment
  - a rule exists that assembles its connection coordinates
  - a schema lookup path exists for it
- **Then**: the dialect is reachable over direct, and register accepts it there
- **Otherwise**: it is unreachable over direct and can connect only over delegated; register rejects the direct pair (DB-I2)
- **Why**: the three can go missing independently, and in fact are missing separately. Lumped together they license
  "it is selectable, so it works", and the operator builds an unreachable pair and learns of it only at query time.

<!-- generated: spec-links — do not edit -->
- **Code**: `DbSource#isReachable` · `DbType` · `InformationSchemaService` · `JdbcDialectConfig#hasDirectDriver`
- **Tests**: `BundledDirectDriverTest` · `DbSourceServiceReachabilityTest` · `JdbcDialectConfigTest`
<!-- /generated -->

#### DB-I2 · An unreachable (dialect, transport) pair is rejected when it is saved
- **When**: a DB Source is saved, by register **or** edit
- **If all**:
  - its (dialect, transport) pair is not reachable (DB-I1)
- **Then**: reject it. Never leave a state that saved successfully and fails at the first query.
- **Otherwise**: save it
- **Why**: a value an operator can select will one day be selected. Moving the failure from registration
  to query moves its cost from the person who configured it to the user who queried, to whom it looks like a
  connection error. The same domain's catalog qualifier already fails at registration (DB-A7), so failure has one moment.

<!-- generated: spec-links — do not edit -->
- **Code**: `DbSource#isReachable` · `DbSourceService#updateConnection` · `DbSourceService#validateReachable`
- **Tests**: `DbSourceServiceReachabilityTest`
<!-- /generated -->

#### DB-I3 · Dialect coverage is set by whether we can stand the DBMS up; customer requests only order the rest
- **Applies to**: which dialects we make reachable, and when
- **Rule**: by default, a DBMS that can be stood up without a license sits in the staging verification environment,
  reachable before any request. Only dialects verifiable solely with a commercial license or paid cloud account wait
  for a request (Appendix, "Request-waiting dialects"). Dialects proven by real deployments: PostgreSQL ·
  Oracle · Microsoft SQL Server · MySQL · Google BigQuery.
- **Why**: each added dialect brought edge cases, and they show only against the real thing. Once there is a place to
  try, the case for not supporting is gone, and the only constraint left is the DBMS we cannot stand up. ⚠️ That place
  is a deployment tier, not the development environment: reachability is not confirmed against the real thing in
  development, so code alone never yields "it works". Unreachability still exists, so when it shows is unchanged
  (DB-I1, DB-I2).

<!-- generated: spec-links — do not edit -->
- **Code**: `DbType` · `JdbcDialectConfig#runtimeDriverJar`
- **Tests**: `BundledDirectDriverTest`
<!-- /generated -->

#### DB-I4 · Identity fields are a fixed set; the dialect owns how each is read
- **Applies to**: the identity fields of every DB Source
- **Rule**: one slot may mean different things per dialect, and adding a dialect adds no field. A file-based DBMS puts
  **the file path in the database name slot** and leaves the network address and credential slots empty. Salesforce
  puts **its instance address in the network address slot** and the External Client App's consumer key in the user
  slot, and leaves port and schema empty. Its database name slot holds the username to query as with OAuth JWT bearer,
  whose private key file name in the DB Source key folder fills the password slot; with the slot empty it connects by
  OAuth Client Credentials, the client secret in the password slot. The authentication method is read from the slots,
  not stored, and the screen has no selector for it: the database name slot is always shown, so what the screen shows is
  what is saved.
- **Why**: Oracle already works this way: SID and service name are mutually exclusive encodings filling *the same
  slot* of the connection descriptor. For a file-based DBMS the file is itself the database, so the same slot fits its
  meaning. A dedicated field per dialect would grow fields with the dialect count and leave most of them blank on
  most DB Sources.

<!-- generated: spec-links — do not edit -->
- **Code**: `DbSourceService#normalizeFilePathCoordinate` · `DbSourceService#normalizeOracleSid` · `DbSourceService#normalizeSalesforceCoordinate` · `DbType#usesFilePathCoordinate` · `SalesforceService#fetchToken`
- **Tests**: `DbSourceServiceFileCoordinateTest` · `DbSourceServiceOracleSidTest`
<!-- /generated -->

#### DB-I5 · A file-based data source opens read-only, and every instance sees the same file at the same path
- **Applies to**: every file-based data source
- **Rule**: read-only is not a value a setting can lift.
- **Why**: in this class of DBMS **a write connection holds the file exclusively**: once one instance opens it for
  write, the others cannot even read. Read-only connections coexist, so read-only is the premise of a multi-instance
  deployment, not a convenience. A copy per instance fails too: the same question to the same DB Source would answer
  differently by instance, unobserved since it looks like no error; and the customer's file is the authoritative
  original they own, not "a copy we can rebuild if lost".

<!-- generated: spec-links — do not edit -->
- **Code**: `JdbcDialectConfig#applyFileDbProperties` · `JdbcDialectConfig#forConnection`
- **Tests**: `JdbcDialectConfigTest`
<!-- /generated -->

#### DB-I6 · An inactive DB Source is neither newly mapped nor serves queries
- **Applies to**: an assignment to a Universe, a query, and a nightly automatic run touching a DB Source
- **Evaluation**: first matching row, top to bottom

| # | Condition | refuse |
|---|---|---|
| 1 | an assignment to a Universe any of whose sources is inactive | yes: the assignment itself |
| 2 | a statement of an already-assigned Universe goes to a source that went inactive later | yes, at execution time |
| 3 | a query **or** a nightly automatic run goes to an inactive DB Source | yes |
| 4 | otherwise | no |

- **Also**: inactive means more than catalog visibility. The refusal is a signal **distinct** from a missing DB
  Source and from a failed connection. An empty state value reads as active.
- **Why**: deactivating is the operator's decision "stop using this data source". Hiding it from lists while queries
  still go out ignores it silently, and the operator cannot see queries going to a DB Source gone from the screen. A
  night exception would keep the decision by day only. One signal for three failures hides which it was, and the
  responses differ. An empty value is no decision; reading it as "stop" honours a decision nobody made. A Universe
  with one dead source fails only statements hitting it, seen only mid-query, so who chose and who pays part.
  Deactivation after assignment cannot be stopped at assignment, so the last point opening the connection takes it.

<!-- generated: spec-links — do not edit -->
- **Code**: `JdbcTemplateResolver#getJdbcTemplateByConnection` · `ProxyService#buildUrl` · `QueryGuardExecuteDataSourceFactory#getOrCreate` · `QueryGuardExecuteService#executeMeasured` · `UniverseCrudService#assignInternal`
- **Tests**: `DbSourceServiceInactiveGateTest` · `InactiveConnectionWaistGateTest` · `QueryGuardNightlyInactiveMidStepTest` · `UniverseAssemblyTest`
<!-- /generated -->

#### DB-I7 · A DB Source is never destroyed; one no longer used stays inactive
- **Applies to**: ending the use of a DB Source
- **Rule**: deactivate touches neither the DB Source's derivatives nor user mappings, and activate brings it back
  exactly where it was. An inactive DB Source stays in the management list.
- **Why**: "stop using this data source" and "throw away everything built on this DB Source" are different decisions.
  Bound into one action, whoever meant the first does the second, and that work (every Semantic Layer Version, tests,
  Document Queries, tuning data) cannot be undone. The price is storage never reclaimed, cheaper than irreversible
  destruction. Absent from the management list, it could not be brought back.

<!-- generated: spec-links — do not edit -->
- **Code**: `DbSourceController` · `DbSourceService#deactivateConnection` · `DbSourceService#getConnections`
- **Tests**: `DbSourceServiceInactiveGateTest`
<!-- /generated -->

#### DB-I8 · A connection info change applies from the next query, and no path to the old info remains
- **Applies to**: a change of schema, address or credentials, and a deactivation
- **Rule**:
  - the change applies to every execution path after it. Invalidate runs **after** the change commits.
    Deactivate causes the same invalidation.
  - **in a multi-instance deployment, instances that did not receive the change behave the same**: an execution path
    carries its connection info's fingerprint and is discarded when the next query brings another fingerprint. Paths no query reaches are compared with the stored connection info
    periodically on each instance and closed (`app.db-pool.stale-sweep-interval-ms`), so another instance can take up
    to that period to release the idle connections of an inactive DB Source.
- **Why**: an execution path is reused with its build-time connection info, so uninvalidated it connects with the old
  info. Invalidating before commit lets a path rebuilt between invalidation and
  commit capture the *not-yet-committed old value*, and that path is never invalidated again. Deactivation needs
  invalidation not because values are stale but so idle connections held open on the customer DB are released.

<!-- generated: spec-links — do not edit -->
- **Code**: `ActiveMainManifestCache#getOrLoad` · `ConnectionPoolCache#get` · `ConnectionPoolSweeper#sweep` · `DbSourceService#evictConnectionPoolsAfterCommit` · `SlVersionSerializer#sourceFingerprint`
- **Tests**: `ConnectionPoolCrossInstanceInvalidationTest` · `DbSourceServicePoolEvictionTest` · `MainManifestCrossInstanceInvalidationTest` · `PipelineEncryptsThroughStoredGatewayTest` · `PipelineLoadsIntoStoredTargetTest` · `QueryGuardNightlyEditMidStepTest` · `StatementRunsOnStoredDbSourceTest`
<!-- /generated -->

#### DB-I9 · A display that points at a DB Source names it by its whole connection coordinates
- **Applies to**: every place that points at a DB Source: pick lists, membership summaries, and other domains naming
  that data source
- **Evaluation**: first matching row, top to bottom

| # | Condition | show |
|---|---|---|
| 1 | the reader is the query agent | no |
| 2 | the reader is a person who came to ask a question | no: where that screen must pick a data source, it shows the **name only**, with no collision suffix |
| 3 | it goes out in a file (SL export) | no: the file carries the coordinates and the reading screen rebuilds the label from them (SL-IIMP5) |
| 4 | otherwise | yes |

- **Also**:
  - the label is one connection URL of dialect, address, port and database name. Empty slots are left out.
    The default schema is appended only when two or more labels coincide, and that is judged **once, over the whole
    catalog**.
  - transport is not in the label: it says how to connect, not which data source, an orthogonal axis.
  - the catalog decides the label and screens only take it. It is derived and never stored, and **never fed back into
    the connection path**.
- **See**: DB-A4 (the edit screen)
- **Why**: fragments repeat a value in two places, and the name slot alone cannot tell apart sources sharing it: a
  screen showing only the database name could not, in principle, show what a multi-source Universe held. A separate human-given name brings a duty to maintain it and a place to go stale; a label composed
  from coordinates stays current with nobody maintaining it. Composed per screen, one source gets a name per screen, and
  per-screen dedup depends on that screen's list scope (active only / all / one group). Fed back, it breaks:
  the display label and the execution's connection descriptor differ in grammar, and delegated transport has no
  execution descriptor at all, so it breaks silently there. It stays from the agent because hiding the physical
  layout is the query domain's decision, and from the asker because it is the deployment topology down to address
  and port; collisions are for those who know the wiring.

<!-- generated: spec-links — do not edit -->
- **Code**: `DbSourceDisplay` · `DbSourceService#labelsByConnectionId` · `SlPayloadSourceResolver` · `UniverseSourceViewService#customerDbSourcesOf`
- **Tests**: `DbSourceDisplayTest` · `DbSourceLabelScopeTest` · `QueryGuardButtonsTest` · `QueryGuardRulesCardTest` · `ResourcesAndUsersVersionTest`
<!-- /generated -->

## 4. Contracts

#### DB-C1 · Registering a DB Source
- **Applies to**: register
- **Rule**: input is dialect, transport, connection coordinates and credentials. An unspecified transport reads as
  direct. An unreachable pair is rejected (DB-I2). Registering makes one catalog row and nothing else: neither the
  Universe wrapping it nor a Semantic Layer Version; assembly makes both (`universe.md`).
- **Why**: what wraps a DB Source is a decision apart from registering it (DB-A6).

<!-- generated: spec-links — do not edit -->
- **Code**: `DbSourceController` · `DbSourceService#createConnection`
- **Tests**: `ConnectionCreationDoesNotBirthUniverseTest` · `DbSourceServiceReachabilityTest`
<!-- /generated -->

#### DB-C2 · Editing a DB Source: not sent is not cleared
- **Applies to**: each field of an edit
- **Evaluation**: first matching row, top to bottom

| # | Condition | edit |
|---|---|---|
| 1 | the password is not sent (empty or the masking value), the place it actually goes changes (dialect, transport, host, port, database or SID — direct Salesforce: host only; direct BigQuery: nowhere), and the coordinate is not a file path | reject: the password must be entered again; diagnose answers the same |
| 2 | the password is sent empty **or** as the masking value | no: the stored password stays |
| 3 | the field is not sent (the active flag, Execute as subject, …) | no: the stored value stays |
| 4 | otherwise | yes |

- **Also**: an edit carrying only connection info never flips the active flag. Once an edit commits, invalidate the
  DB Source's execution paths (DB-I8).
- **Why**: an edit screen assembles and sends only connection info, so a setting nobody touched must not reset quietly.
  Row 1: the stored password must not follow a changed destination (RV-C3 row 7); a file path has no password to enter.
  A field the password never travels with does not count: Salesforce's database slot is the JWT bearer user, and a
  BigQuery password slot is a key file name — editing them, from the screen or the operator tools alike, asks for nothing.

<!-- generated: spec-links — do not edit -->
- **Code**: `DbSourceService#updateConnection` · `ResourcesRestorer` · `SetupService`
- **Tests**: `DbSourceEditKeepsUnsentTransportTest` · `DbSourceSameTargetTest` · `DbSourceServiceInactiveGateTest` · `DbSourceServicePoolEvictionTest` · `ExecuteAsSettingServiceTest` · `SetupRecoordinateKeepsActiveFlagTest`
<!-- /generated -->

#### DB-C3 · Deactivating and activating a DB Source
- **Applies to**: deactivate and activate
- **Rule**: a dedicated action on the active flag. There is no deletion (DB-I7). Deactivate invalidates execution
  paths (DB-I8); activate restores nothing, because nothing was deleted.
- **Why**: see DB-I7.

<!-- generated: spec-links — do not edit -->
- **Code**: `DbSourceController` · `DbSourceService#activateConnection` · `DbSourceService#deactivateConnection`
- **Tests**: `DbSourceServiceInactiveGateTest`
<!-- /generated -->

#### DB-C4 · Diagnosis is always available
- **Applies to**: diagnose
- **Rule**: diagnose runs whether the DB Source is active or inactive.
- **Why**: fixing an inactive DB Source to bring it back requires checking that the fixed values actually connect;
  blocking diagnosis blocks the way back.

<!-- generated: spec-links — do not edit -->
- **Code**: `BigQueryService#testConnection` · `ConnectionTester#test` · `DbSourceController#test` · `JdbcTemplateResolver#getJdbcTemplateByConnection`
- **Tests**: none
<!-- /generated -->

#### DB-C6 · Execute as subject
- **When**: a DB Source with Execute as subject on is saved
- **Evaluation**: first matching row, top to bottom

| # | Condition | reject |
|---|---|---|
| 1 | the transport is delegated | yes (DB-A9) |
| 2 | the dialect has no way to switch the session's identity: BigQuery (SDK), Salesforce (every query runs as the External Client App's run-as user), Databricks (delegated only), Tibero (not yet supported), ClickHouse, CUBRID, and the embedded DuckDB and SQLite (no accounts) | yes |
| 3 | otherwise | no: save |

- **Also**:
  - a per-DB Source switch, **off by default**. On, every execution to that DB Source switches its session to the
    execution subject's DB identity (SX-I10). It comes with a **role name format** holding one place for the subject's
    user id (e.g. `{{userId}}`, `quvi_{{userId}}`) and a **lowercase** flag.
  - rejecting at save is DB-I2's rule: no state saved yet failing at first execution. Partial edits follow DB-C2.
  - changing it does not invalidate execution paths: the switch applies per execution and never sits in the pool.
  - each dialect switches by its own statement and reverts it after the statement: PostgreSQL `SET LOCAL ROLE`,
    SQL Server `EXECUTE AS USER`, Oracle proxy session, MySQL·MariaDB `SET ROLE`, Snowflake `USE ROLE` with secondary
    roles off, Redshift `SET SESSION AUTHORIZATION` (the account must be a superuser), Db2 `SET SESSION_USER`, Sybase ASE
    `set proxy`, SAP IQ `SETUSER`. A revert that fails drops the connection rather than return it to the pool.
  - a switch that would not narrow is refused before anything runs: on MySQL·MariaDB a role adds to the account's own
    grants, so an account holding direct data privileges is refused (grant it data access only through roles).
- **See**: DB-C8 (when the setting cannot be read)
- **Why**: it presumes the customer DB has a role per person and the connection account may switch into it, so it
  cannot be the default (ADR [0167](../adr/0167-direct-connections-run-as-the-subject-when-the-connection-says-so.md)).
  A dialect's own limit (MySQL·MariaDB roles only add, Redshift needs a superuser) is a premise of the same kind, so it
  opens the dialect rather than close it (ADR [z6m8qn](../adr/z6m8qn-execute-as-subject-opens-on-every-dialect-that-has-a-way-to-switch.md)).

<!-- generated: spec-links — do not edit -->
- **Code**: `DbSourceService#updateConnection` · `ExecuteAsSettingService#rejectEditThatStrandsSetting` · `ExecuteAsSettingService#save` · `ExecuteAsSettingService#supports` · `JdbcSubjectSession#support`
- **Tests**: `DbSourceServiceExecuteAsEditTest` · `ExecuteAsSettingServiceTest` · `ExecuteAsSubjectSeamIntegrationTest`
<!-- /generated -->

#### DB-C7 · Default schema
- **Applies to**: a query that does not name a schema
- **Evaluation**: first matching row, top to bottom

| # | Condition | qualify |
|---|---|---|
| 1 | the DB Source has a default schema | with it |
| 2 | the dialect has a conventional default and the DB Source's transport may presume it | with that |
| 3 | otherwise | no: left unqualified |

- **Also**: an approved write (SX-C6) is qualified in its text where the dialect sets no session default schema; a
  system catalog every account reads unqualified, and the dialect's pseudo table, stay as written.
- **See**: DB-A3 (a delegated DB Source does not presume it: the gateway's session decides its default schema, and
  that reason is shown where the schema is set and where a Semantic Table's schema is left empty)
- **Why**: unqualified is the last resort, only where nothing names a schema. A convention holds for a session quvi-data
  opens itself; behind a gateway quvi-data cannot tell which schema the session starts in, so guessing would send the query
  to the wrong schema rather than leave it to the gateway.

<!-- generated: spec-links — do not edit -->
- **Code**: `InformationSchemaIntrospectionStrategy#defaultSchema` · `InformationSchemaService#resolveSchema` · `JdbcDialectConfig#qualifiesSchemaInSql` · `ProxyIntrospectionStrategy#defaultSchema` · `SlVersionSerializer` · `WriteSchemaQualifier#qualify`
- **Tests**: `DbSourcesSettingAreaTest` · `InformationSchemaServiceTest` · `JdbcDialectConfigTest` · `ProfilingStatementTest` · `SemanticRewritePhysicalNameTest` · `WriteNameResolutionTest` · `WriteSchemaQualifierTest`
<!-- /generated -->

#### DB-C8 · An unreadable Execute as subject setting refuses execution
- **When**: an execution goes to a DB Source
- **If all**:
  - its Execute as subject setting cannot be read
- **Then**: refuse every execution on that DB Source
- **Otherwise**: run as the setting says (DB-C6)
- **Why**: read as "off", a connection meant to be narrowed to the subject goes out as the connection account, with
  wider permission than the operator who turned it on expected. Other settings pass a read failure leniently; this
  goes the other way, and the dividing axis is **whether being wrong widens or narrows**.

<!-- generated: spec-links — do not edit -->
- **Code**: `ExecuteAsSettingService#current` · `JdbcSubjectSession#run` · `SqlExecutor`
- **Tests**: `ExecuteAsSettingServiceTest`
<!-- /generated -->

#### DB-C9 · Who writes a DB Source, and through which door
- **Applies to**: register, edit, deactivate and activate
- **Rule**:
  - only a System Admin does them, and only a System Admin reads the management list (DB-A5).
  - they go out as a confirmation card that System Admin confirms: the agent reads the DB Sources with
    `ReadResources` and raises the card with `EditResources`; the agent's call saves nothing. The DB Sources screen is
    the other door, on the same core path (UX-I20), so a card's save follows DB-C1, DB-C2 and DB-C3 exactly as the screen's.
  - a credential (password, gateway authorization value, key file name) is typed by the confirming person
    and never passes through the agent. A read shows whether one is set, never its value. A password may instead
    arrive as a sealed value, which is not a secret and may pass through the agent (SEC-I10); the press and the
    System Admin stay.
  - Execute as subject (DB-C6) and writes (DB-C10) are permission settings and go out the same way, on a card a System
    Admin confirms (UX-I20).
- **Why**: a DB Source is shared across Universes, so a Universe Admin writing it would change connections other
  Universes use (DB-A6). A card keeps the write the confirming person's while the operator tools stay the main door, and a
  credential in the conversation would be kept in its record.

<!-- generated: spec-links — do not edit -->
- **Code**: `DbSourceController` · `DbSourcesSettingArea` · `EditSettingAreasHandler` · `ReadSettingAreasHandler`
- **Tests**: `DbSourcesSettingAreaTest` · `PermissionSettingAreasTest`
<!-- /generated -->

#### DB-C10 · Writes
- **When**: a DB Source with writes on is saved
- **Evaluation**: first matching row, top to bottom

| # | Condition | reject |
|---|---|---|
| 1 | the transport is delegated | yes: the gateway runs the statement under the customer side's own account and rules (PX-I5), so no account quvi-data can name stands as the boundary (DB-A11) |
| 2 | the transport cannot run a write in one transaction (BigQuery, Salesforce: DB-A3) | yes: the reason the transport gives, so a switch that saved never fails at the first write |
| 3 | the data source is file-based | yes: it opens read-only (DB-I5) |
| 4 | otherwise | no: save |

- **Also**:
  - a per-DB Source switch, **off by default**. On, a write `ExecuteSql` sends to that DB Source is asked wherever a
    person can be asked (SX-C6); off, it is refused. It names no caller: a caller that cannot ask runs no write.
  - only a System Admin turns it on or off (DB-C9). Changing it applies from the next statement.
  - turning it on asks nothing of the DB Source's Access Rules; SX-C6 checks the tables each write touches every time.
  - a Pipeline loads only into a DB Source with writes on, and only into the objects it created there (DP-I2); turning
    writes off makes its next run fail, not skip.
- **Why**: writes presume an account the customer granted for them, so they cannot be the default. The switch sits on
  the DB Source, not on a node: the account the switch trusts is the DB Source's and only a System Admin changes it,
  while a node's settings live in a Universe's Version, so a Universe could open writes on a DB Source other Universes
  share (DB-A6). It names no caller because SX-C6 row 5 already keeps every caller that cannot ask from running one
  (ADR ettnq4). The account's grants stay the boundary (DB-A11).

<!-- generated: spec-links — do not edit -->
- **Code**: `DbSource#writesEnabled` · `DbSourceController#saveWrites` · `DbSourceService#updateConnection` · `DbSourceWritesSettingArea` · `WriteSettingService#opens` · `WriteSettingService#rejectEditThatStrandsSetting` · `WriteSettingService#save`
- **Tests**: `DbSourceWritesColumnTest` · `PermissionSettingAreasTest` · `WriteSettingServiceTest`
<!-- /generated -->

#### DB-C11 · Statement rules
- **Applies to**: the set of statement rules a DB Source carries
- **Rule**:
  - a statement rule refuses a kind of statement a person or an agent wrote, on that DB Source only (SX-C7). Each
    rule has a key the product defines; the set a DB Source has on is stored as keys. A key the product does not
    define is refused on save and never stored.
  - the set is **empty by default**: no rule is on, and a DB Source that never set one behaves as before.
  - the rules the product defines:

| Key | Refuses |
|---|---|
| `select-star` | a SELECT whose output list holds `*` or `t.*` (SX-C7). `COUNT(*)` and other function calls over `*` are not refused |

  - only a System Admin turns a rule on or off, and on the same doors as writes (DB-C9): the DB Sources screen and a
    confirmation card. Changing it applies from the next statement.
  - turning a rule on asks nothing of the DB Source's Access Rules, and a rule never widens what a statement may
    do: SX-C3 and SX-C6 judge it as before.
- **See**: YJ-Q048 (a Guard Rule judges the physical SQL after names are substituted; a statement rule judges the written text before)
- **Why**: a security requirement ("no unbounded read") applies to a whole database, not to one Universe, and a
  DB Source is shared across Universes (DB-A6). One set on the DB Source gives every door that reaches it the same
  answer. A set of keys, not a column per rule, so a new rule is a new key and not a new schema; the product owns the
  allowed keys so a stored value never names a rule nobody can run.

<!-- generated: spec-links — do not edit -->
- **Code**: `DbSource#statementRules` · `DbSourceController#saveStatementRules` · `DbSourceStatementRulesSettingArea` · `StatementRule` · `StatementRuleService#save` · `StatementRules#check`
- **Tests**: `StatementRuleServiceTest` · `StatementRulesTest`
<!-- /generated -->

#### DB-C12 · Result row cap
- **Applies to**: the result row cap a DB Source carries
- **Rule**:
  - one whole number of rows, or none. **None is the default**: a DB Source that never set one reads a result of any
    size, as before (NR-I5).
  - a value below 1 is refused on save and nothing is stored. Unlimited is sent as an explicit none; a request that
    does not name the cap is refused, not read as unlimited.
  - only a System Admin sets it, on the same doors as statement rules (DB-C9): the DB Sources screen and a
    confirmation card. A change applies from the next statement.
  - which statements it judges, and how, is SX-C8; it also bounds the rows an approved write changes, which roll back
    whole over it (SX-C10).
- **Why**: a requirement on how many rows may leave a database ("a query whose result passes N rows must not be
  output") applies to the whole database, as a statement rule does (DB-C11), and a DB Source is shared across Universes
  (DB-A6). One number on the DB Source gives every door to that database the same answer, writes included: a second
  number for rows changed can be split off when a customer asks (ADR kbamkg). A request that omits the cap
  is refused because a cap set for a security requirement must not be lifted by an empty request.

<!-- generated: spec-links — do not edit -->
- **Code**: `DbSource#resultRowCap` · `DbSourceController#saveResultRowCap` · `DbSourceResultRowCapSettingArea` · `ResultRowCapService#save`
- **Tests**: `ResultRowCapServiceTest`
<!-- /generated -->

## 5. Intended asymmetries / exceptions (preventing false positives)

#### DB-A1 · One identity slot reads differently per dialect
- **Applies to**: identity fields (DB-I4)
- **Rule**: from code alone a field with several meanings looks like a defect; it is the base rule of dialect
  extension. A dedicated field per dialect is the violation.
- **Why**: see DB-I4.

<!-- generated: spec-links — do not edit -->
- **Code**: `DbSource#sid` · `DbSource#usesFilePathCoordinate` · `DbSourceService#normalizeFilePathCoordinate` · `DbSourceService#normalizeOracleSid`
- **Tests**: `DbSourceServiceFileCoordinateTest`
<!-- /generated -->

#### DB-A2 · The selectable dialect list differs from the proven list
- **Applies to**: dialects (DB-I3)
- **Rule**: reachable dialects with no real deployment exist, a direct result of preparing before requests, not a
  sign of incompleteness.
- **Why**: proof is made by customers, so we cannot bring it forward.

<!-- generated: spec-links — do not edit -->
- **Code**: `DbSource#isReachable` · `DbType`
- **Tests**: none
<!-- /generated -->

#### DB-A3 · How a DB Source connects is not what it can do
- **Applies to**: every DB Source; the two axes are its dialect and its transport (JDBC, PROXY, or the SDK or API a
  dialect connects by — today BigQuery and Salesforce)
- **Rule**:
  - the dialect alone decides the grammar — how SQL text is read and written: parsing, Code Mapping and quoting never
    look at the transport. The transport changes the SQL text only where a delegated DB Source hands work to the
    gateway, and these are the only such duties:
    - an Access Rule placeholder quvi-data cannot fill stays in the text for the gateway to fill (AS-I4, PX-I4)
    - every value quvi-data puts into the text is inlined, because no bind parameter crosses to the gateway (PX-I4)
    - encryption marks are added only on PROXY (PX-IENC5)
    - a row cap or a page clause goes into the text where the gateway receives the whole result (NR-I17)
  - the transport decides only how the DB is touched. Each transport answers, for every operation that touches the DB
    (reading in pages, the statement time limit, cancelling a running statement, the dialect's conventional default
    schema when the Schema field is empty, Query Guard's measured run, switching the session identity, running an
    approved write in one transaction), whether it
    can, and when it cannot, why; that answer is the only place a feature is withheld for a transport, and the reason
    is shown, never a silent skip
  - an SDK-based dialect does through its SDK everything its SDK can do, schema lookup included (PX-I6). For BigQuery
    the only things it cannot do are switch the session identity (DB-C6) and run an approved write in one transaction
    (DB-C10)
  - Salesforce reads in pages and with typed results (the types come from the object metadata, the result carries none).
    It cannot set a statement time limit, cancel a running query, presume a default schema (there is none), run Query
    Guard's measured run (nothing can cut a run at the cap), switch the session identity or run a write in one
    transaction; a stop only leaves the
    remaining pages unread. The one exception to cancel is a federation extraction read through a Bulk API 2.0 query
    job, which is aborted on a stop; the answer stays "cannot" because it holds for that path alone. Query Guard shows
    why it does not measure, and saving Execute as shows why it cannot switch; the time limit and cancel have no such
    place, so a connection test that succeeds names both with their reasons. A connection test that fails shows the
    reason Salesforce gave and what to check (the app's flow, run-as user, client id and secret), not the raw response
  - Salesforce's schema lookup lists every queryable object, standard and custom (`__c`), as a table and its fields as
    columns. A lookup or master-detail field carries in its column comment which of the two it is, the objects it
    points at and the relationship name a path reads them by (`Account.Name`, `Opportunity__r.Name`). SOQL has no JOIN,
    so that comment is where a query writer learns the path: importing the object puts it in the semantic column's
    description, which the agent's table schema shows
  - what quvi-data itself builds for a Salesforce DB Source is SOQL, because the dialect decides the grammar: a table
    preview or download lists the fields by name (no `*`; a `base64` field, which a multi-row query refuses, is left
    out) and writes filters and sort into that one SELECT, each filter value in its field's own type; a value list
    counts by `Id` with `LIMIT` inside one page
  - a dialect that is only delegated (Databricks) is not SDK-based: it has no direct path, and goes through PROXY
- **Why**: excluding a transport from a feature at one gate took BigQuery out of everything behind that gate (schema
  lookup took the Semantic Layer, the SQL editor and analysis evidence with it). More SDK-based dialects may come; each
  must declare every operation, so a missing one is caught where it is declared rather than found by a customer.

<!-- generated: spec-links — do not edit -->
- **Code**: `BigQueryIntrospectionStrategy` · `BigQueryService#queryConfig` · `DbBrowseService#flatSelect` · `DbSource#supports` · `DbTransport#support` · `InformationSchemaService#strategyFor` · `SalesforceIntrospectionStrategy` · `SalesforceService`
- **Tests**: `BigQueryIntrospectionStrategyTest` · `DbTypeDirectTransportTest` · `FederationTransportSupportTest` · `InformationSchemaServiceTest` · `QueryGuardBigQueryMeasuredRunTest` · `QueryGuardStageUnsupportedTransportTest` · `SalesforceConnectionTestFailureTest` · `SalesforceRelationshipInSchemaTest` · `TransportSupportTest`
<!-- /generated -->

#### DB-A4 · The display that points and the display that edits differ
- **Applies to**: the connection edit screen (DB-I9)
- **Rule**: only the connection edit works on one fragment per slot, by intent, and it still shows the
  composed label so an edit's result reads at once.
- **Why**: that screen exists to find the field to fix, so the fragment is its unit.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### DB-A5 · There are two DB Source lists
- **Applies to**: lists of DB Sources (DB-I7)
- **Rule**: a place that picks the target of new work shows active DB Sources only; the management list shows inactive
  ones too.
- **Why**: neither an unpickable item among the choices nor a DB Source to bring back that shows nowhere is acceptable.

<!-- generated: spec-links — do not edit -->
- **Code**: `DbSourceController#getConnections` · `DbSourceService#getActiveConnections` · `DbSourceService#getConnections`
- **Tests**: `DbSourceServiceInactiveGateTest` · `NotificationConditionSourceActiveTest`
<!-- /generated -->

#### DB-A6 · Creating a DB Source and deciding who stands before it are different work
- **Applies to**: DB Sources and Universe assignment
- **Rule**: an operator registers and activates DB Sources; assigning people to the Universe wrapping them is done
  by **that Universe's Universe Admins** (or a System Admin or Access Admin; UNI-I1 says who), and users do not pick their own Universe.
- **Why**: connection info is an operational asset not for anyone to touch, and deciding a Universe is an operation on
  the Universe *itself*, a decision apart from making a source.

<!-- generated: spec-links — do not edit -->
- **Code**: `DbSourceController` · `SecurityConfig` · `UniverseCrudService#assign` · `UniverseScopeGuard#requireAssigner`
- **Tests**: `ConnectionCreationDoesNotBirthUniverseTest` · `UniverseAssignerGateTest`
<!-- /generated -->

#### DB-A7 · Save-time validation differs in strength per field
- **When**: a DB Source is saved
- **Evaluation**: first matching row, top to bottom

| # | Condition | reject |
|---|---|---|
| 1 | the (dialect, transport) pair is unreachable (DB-I2) | yes |
| 2 | the catalog qualifier is malformed | yes |
| 3 | the catalog is left empty | no: warn |
| 4 | otherwise | no |

- **Why**: an empty catalog is a legitimate setting in which the gateway qualifies by itself; the mix of reject and
  warn is intended.

<!-- generated: spec-links — do not edit -->
- **Code**: `DbSourceService#validateCatalogQualifier` · `DbSourceService#validateReachable`
- **Tests**: `DbSourceServiceCatalogValidationTest` · `DbSourceServiceReachabilityTest` · `ResourcesAndUsersVersionTest`
<!-- /generated -->

#### DB-A8 · The transport axis has two values; delegated (`PROXY`) takes every path that is not direct
- **Applies to**: the transport axis
- **Rule**: MCP is one such path, not an axis of its own: it is itself one endpoint and can sit behind the proxy.
- **Why**: a third value would split the same judgment from place to place (PX-A6).

<!-- generated: spec-links — do not edit -->
- **Code**: `ConnectionType` · `DbSource#transport` · `DbTransport`
- **Tests**: none
<!-- /generated -->

#### DB-A9 · Execute as subject cannot be on over delegated transport
- **Applies to**: Execute as subject (DB-C6)
- **Rule**: the gateway already does the same, and quvi-data does not touch that session.
- **Why**: allowing it would make a setting that is on and does nothing.

<!-- generated: spec-links — do not edit -->
- **Code**: `DbSourceService#updateConnection` · `ExecuteAsSettingService#rejectEditThatStrandsSetting` · `ExecuteAsSettingService#save` · `JdbcSubjectSession#run`
- **Tests**: `DbSourceServiceExecuteAsEditTest` · `ExecuteAsSettingServiceTest`
<!-- /generated -->

#### DB-A10 · A DB Source's definition lives in Resources Version, not in a Semantic Layer Version
- **Applies to**: history of DB Source definitions (`resources_version.md`)
- **Rule**: credentials leave only the fact that they changed, without the value.
- **Why**: several Universes share the resource, so no single Universe's Version can hold it.

<!-- generated: spec-links — do not edit -->
- **Code**: `CheckpointVersionService#record` · `DbSourceService#updateConnection` · `DbSourceService#versionState` · `ResourcesRestorer#restoreDbSource`
- **Tests**: `ResourcesAndUsersVersionTest`
<!-- /generated -->

#### DB-A11 · Writes on does not mean quvi-data guards the data
- **Applies to**: a DB Source with writes on (DB-C10)
- **Rule**: quvi-data's judgment (SX-C3) and the person's approval (SX-C6) are not a security boundary. What a write can
  reach is what the DB Source account is granted, and its time and connection limits and revoked functions are what hold
  when quvi-data misjudges.
- **Why**: a judgment over text misses a user-defined function or an unknown side effect by construction; only the
  DB enforces grants on every statement.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

## 6. Out of scope

- **Encryption and key handling of credentials**: `secret_at_rest.md` is the single source.
- **Each transport's wire contract and type vocabulary**: `proxy.md`. This spec treats transport only as an *axis*,
  not what each transport exchanges.
- **Dialect compatibility of the DBMS quvi-data itself runs on**: `multidialect_db_verification.md`; only the name is shared.
- **File-shaped data in general** (spreadsheets, documents, files to extract from): not this domain. Permanent prose
  reaches quvi-data through a Document Query on a DB Source (`document.md`); a file attached to a conversation goes to
  the conversation's agent workspace (DOC-I8). A file-based *DBMS* is this domain, not outside it (DB-I4).
- **SQL generation quality per dialect**: the agent that writes the SQL. This domain decides only "which dialect".
- **Who takes part in per-DB Source performance tuning**: see Open questions.

## Appendix

### Open questions

- **Delegated transport in live-measurement work**: whether work that needs a live connection (streaming, tuning from
  measurements) excludes delegated transport is open. Whether round-trip time can serve as evidence that "this SQL
  is slow" has no answer, and the old exclusion's basis is itself stale since the tuning domain separated from the
  DB Source's dialect.

### Request-waiting dialects

DB-I3's "a request sets the order" side: how far each has come, what moves it. This list is the canon of
request-waiting dialects. Parsing is ours ([ADR 0115](../adr/0115-sql-parsing-moves-in-jvm-dialects-become-ours.md)),
so the grammar layer, parent choice and type vocabulary finish without a server; only connection, introspection and
execution need a server (or delegation).

- **Sybase ASE** (opened at a customer's request): the grammar layer locks every measured failure by round trip;
  `TOP`, `FOR READ ONLY` etc. rest only on a 47-line vendor-doc corpus. An independent dialect; its definition carries
  why it is not attached to `tsql` and the `quoted_identifier` off assumption.
  **Direct opens with a driver the deployment supplies**: jConnect (`jconn42.jar`) is not on Central and is SAP
  commercial, so it is not shipped. Direct opens only on an instance with that jar on the classpath; else register
  rejects. The deployment puts the jar in the driver folder (`/app/drivers`, `QUVI_JDBC_DRIVER_DIR` in
  `.env`) and restarts; the rejection message names the jar. Connection coordinates (path form `host:port/db`) and
  introspection (JDBC `DatabaseMetaData`) are filled in, but **it has never connected**. The socket read timeout
  property is empty until measured. Moving the grammar layer needs from the customer **(1)** the ASE version: whether
  `TOP` exists; before it the row cap cannot go in the statement and the gateway must cut **(2)** the
  `quoted_identifier` setting: where on, `"…"` is an identifier, needing its own token and changing the unquoted
  identifier rule **(3)** a first real connection: jConnect metadata procedures installed?, charset (`CHARSET`), type
  table reflection **(4)** an operational SQL corpus for `sqlast/dialect/sybase.sql`; lines it cannot read are the
  next work list **(5)** dev instance access (no free edition, so no container check). No corpus, no next layer.
- **SAP IQ** (a deployment's request, IQ 16.1): a **different db_type** (`SAP_IQ`) from ASE. Driver (jConnect),
  introspection (`DatabaseMetaData`) and driver supply match ASE, but IQ, of the SQL Anywhere line, reads `"…"` as an
  identifier (`quoted_identifier` on by default). One dialect for both would turn one side's
  `WHERE "col" = 'x'` into a constant comparison with no error. The independent dialect `sap_iq` reads `"…"` and `[…]`
  identifiers, `TOP n [START AT m]` and the spaced `CURRENT DATE`, and opens no ASE-only syntax (`*=`, lock hints,
  `alias = expr`). Coordinates are `?ServiceName=<db>`, as in the deployment's DBeaver. **Grammar, type table and row
  cap all rest on vendor docs; it has never connected.** Moving it needs **(1)** an operational SQL corpus for
  `sqlast/dialect/sap_iq.sql` **(2)** a first real connection: actual `quoted_identifier`, metadata procedures
  installed?, string length function (`CHAR_LENGTH`) available?, type table reflection **(3)** the socket read timeout
  property name, measured.
- **Db2 (LUW)**: independent dialect, corpus and TPC gold are closed, and dialect-it has its own seam leg, but
  **with no docker in the environment it has never run.** **Direct opens with a driver the deployment supplies**, the
  same rule as Sybase: `jcc` is on Maven Central but under the IBM IPLA license, so it is not shipped; the deployment
  puts the jar (`db2jcc4.jar`) in the driver folder (`/app/drivers`) and restarts. (`jcc` stays in test scope for
  dialect-it, so **the test classpath always has the driver** — a test cannot assume it is absent.) The direct URL and
  driver class were filled in without a server, so **it has never connected**. Introspection reads
  `DatabaseMetaData` rather than guessing SYSCAT queries. Still unmeasured: **(1)** the first real connection **(2)**
  the metadata API against a real server (system schemas hidden, remarks) **(3)** the socket read timeout property
  name. After the first green: pin the image tag. z/OS and IBM i are separate.
- **Tibero**: reading as the `oracle` dialect is locked; no dialect of its own is needed. **Direct opens with a driver
  the deployment supplies**, the same rule as Sybase: the driver is not on Maven Central, so the deployment puts the
  jar (`tibero6-jdbc.jar`) in the driver folder (`/app/drivers`) and restarts. The direct URL and driver class were
  filled in without the jar, so **it has never connected**. Introspection reuses the Oracle strategy on the assumption
  that the Oracle dictionary views work as is. Still unmeasured, closed only with an instance: **(1)** the first real
  connection (URL form, driver class) **(2)** whether the Oracle dictionary views work as is **(3)** the socket read
  timeout property name.
- **ClickHouse**: all four layers are open: a parentless dedicated dialect (80-line round trip), direct (JDBC) and
  delegated (`PROXY`) both. The dialect definition carries why a parent must not be chosen by pass rate (silent
  misparsing). The driver (`clickhouse-jdbc`, over HTTP) is on Central and shipped. Introspection reads `system.*`,
  not `information_schema`, whose `is_nullable` is not ANSI and would read every column as NOT NULL. The dialect-it
  `clickhouse` leg has run against a real server; its `실행됨 80` is the ratchet floor. **Not yet measured**: the
  delegated vendor type table rests on vendor docs; only the types of the columns that leg plants are measured. A source with
  Writes on asks for uncompressed answers: the answer to a write is empty, and the driver fails to unpack it.
- **CUBRID**: all four layers are open: a parentless dedicated dialect (28-line round trip), direct (JDBC) and
  delegated (`PROXY`) both. The dialect definition carries why no parent: MySQL grammar and an Oracle surface share one
  server, so either parent rejects half. The driver comes from maven.cubrid.org, not Central, and is shipped (BSD; its
  license differs from the engine's GPL). The type table is driver-measured. **Three not yet asked**: **(1)** the
  dialect-it `cubrid` leg **has never run** (no docker); the first green is the real start, and its `실행됨 n`
  becomes the ratchet floor **(2)** the identifier folding direction of introspection (`db_class`/`db_attribute`) is
  not measured: it queries assuming owners upper-case and class names lower-case **(3)** the driver reports the four
  TZ/LTZ types as `Types.TIMESTAMP`, so **both direct and delegated drop the offset**; raising it means raising both
  paths together (with the CUBRID column of the delegated type table).
- **SQLite** (opened to use the public BIRD benchmark for internal evaluation): three direct (JDBC) layers are open: a
  parentless dedicated dialect, file-based connection (DB-I4 and DB-I5, as for DuckDB), and introspection reading
  `sqlite_master` and `pragma_table_info`. The engine is inside the driver, so it was measured serverless (a seam test
  round-trips a real file). Of BIRD's 10,962 gold SQL, 10,959 parse and the regenerated SQL parses back to the same
  tree. **The ones it cannot read**: identifiers written in single quotes like `T2.'Group'` (where no string can
  stand SQLite re-reads them as identifiers; 2) and `end` used as an alias (1). SQL assembly wraps identifiers in
  backticks: with `"…"`, if no column has that name SQLite re-reads it as a string, and WHERE becomes a constant
  comparison with no error. Result types follow each value's storage class (integer, real, text, BLOB), not the
  declaration; trusting the declaration truncates `NUMERIC` to integer on load. The delegated vendor type table is
  empty (read only by carrier token and JDBC code).
- **Measured only**: parents are set from 25-line candidate corpora each (`sqlast/candidates/*.sql`, from vendor docs,
  not customer SQL), so a request leaves "implement" rather than "measure, then decide". **SAP HANA** independent
  dialect, postgres-style tokenizer with only `TOP` from tsql; a 16GB server, so the grammar layer only without a
  server · **Trino** parent `postgres`, shallow gap; lambda `->` reads as the JSON arrow and needs a one-line hook;
  catalog 3-part qualification `true` · **Vertica** parent `postgres`, shallow gap · **Informix** independent dialect,
  no parent, nine syntax forms of its own (`FIRST/SKIP`, `n UNITS DAY`, `TODAY`). The three (Vertica, Trino, Informix)
  share a candidate-server seam leg in dialect-it that **also has never run**; the first output's `실행됨 n` becomes the
  ratchet floor.
- **Excluded after review**: Greenplum (no new adoption) · Synapse/Fabric (start from the `tsql` approximation) ·
  Altibase and GoldiLocks (not analytic query targets; HANA is not in this basket: as SAP ERP's only backend its
  demand is real, and only test server cost holds it back) · PG/MySQL wire-compatible DBMS (CockroachDB, TiDB, …;
  registered under an existing dialect, not counted as candidates) · Teradata (no free edition or self-hosting; on
  request, the same procedure as Sybase).
- **Amazon Redshift**: opened ahead of a request although it needs a paid account to verify (DB-I3 would wait): the
  driver is Apache-2.0 and the work is the same as the other direct-open dialects. **Direct opens with a driver the
  deployment supplies** (`redshift-jdbc42.jar` in `/app/drivers`). The dialect is `postgres`; introspection reuses the
  information_schema path, **without** function listing and comment lookup (unmeasured; a wrong guess in the function
  catalog would fail the table list too). It has never connected: the first real connection, the socket read timeout
  property name, and whether `pg_description` answers are still open.
- **Databricks** stays delegated-only: its direct URL needs an `httpPath` that no `DbSource` slot carries.

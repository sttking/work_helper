# Multi-dialect DB Verification — Business Intent

> ID prefix: MDV
> Related: `../../README.md` §"남의 infra 를 가정하지 않는다" (why the premise pays),
>   `../adr/0004-vendor-neutral-db-portability.md` (why vendor-neutral),
>   `../adr/0006-baseline-snapshot-deployment-and-multidialect-verification.md` (deployment modes, harness),
>   `data_layer.md` (canonical store rules).

## 1. Purpose / Why

quvi-data is delivered into contexts whose DBMS we do not choose (ADR 0004). The goal is **not** to keep
every DBMS green: while no customer goes to a dialect, keeping it green creates no value. The
requirement is lower: **when delivery to a DBMS is requested, what will break there must be
reproducible and detectable *before* deployment.** The product is a **fault-detection capability**,
not "passing multi-DBMS support": tools called on demand that expose a dialect's deployment faults
on a real engine. Cost is bound to *detection readiness*; a request triggers the fix. Without it,
what breaks is learned at the deployment site (MDV-I2).

## 2. Vocabulary

### States

| State | Meaning |
|---|---|
| PASS | The leg exposed no fault. A dialect whose legs pass is *green*. |
| FAIL | The leg exposed a fault as a real engine error: *red*. |
| SKIPPED | The leg had nothing to verify (no baseline exists, MDV-C2). Not a failure. |
| known-red | A non-target dialect's leg, red on purpose: the honest signal of "not yet requested", not a bug. |

### Actions

| Action | Meaning |
|---|---|
| replay | Apply the whole changelog fresh to an empty DB of the dialect (replay path). |
| baseline-apply | Seed the DDL snapshot and `changelog_inserts`, then apply only the incremental changesets (baseline path). |
| run | Execute a verification leg or check. |
| report | Output each leg's result as it is (PASS / FAIL / SKIPPED), with a machine-parsable marker. |
| exclude | Leave a leg out of the default verification set. |
| block | Refuse to pass an artifact; a generator that is blocked stops. |

### Other terms

- **dialect**: the kind of DBMS **quvi-data itself runs on**. The set is open: any commercial DBMS a
  customer runs is a candidate (ADR 0004), and there is no fixed list. Harness legs exist today for
  `pg`, `mysql`, `oracle` and `mssql`; a DBMS without a leg gets one when it is requested. ⚠️ Only the name is shared with the dialect of
  `db_connection.md` (a customer data source's SQL grammar); it is a different axis.
- **deployment target**: a dialect a deployment has been requested for. The **default verification
  set** is the legs that run when no dialect is named: the verified set, today `pg`.
- **deployment fault**: a problem that appears when deploying to a dialect. Four kinds:
  - **schema-apply fault**: the DDL or changelog does not apply on that dialect at all (syntax, type, order).
  - **version fault**: a specific *version* of the dialect is incompatible (e.g. BOOLEAN, JSON,
    `IF EXISTS`: Oracle 19c rejects them, the 23ai/21c superset containers accept them).
  - **silent-skip data fault**: a `dbms`-gated backfill is skipped silently on non-PG, so data is
    missing or diverges (apply succeeds, the data is wrong).
  - **runtime-query fault**: SQL the app sends *at runtime* does not work on that dialect.
- **harness**: the tools that expose these faults *before* deployment; its standing is the
  detection capability.
- **replay path**: models environments deployed to often.
- **baseline path**: models new, rare and air-gap environments (ADR 0006 §2).
- **19c gate**: a check that blocks Oracle 19c incompatibilities *statically* (MDV-I3, MDV-C3).

## 3. Invariants

#### MDV-I1 · Detectability is this domain's product
- **Applies to**: every DBMS quvi-data may run on
- **Rule**: a path exists that reproduces that dialect's deployment faults on demand, *before*
  deployment. Whether a dialect is green or red now is not a failure (MDV-I4).
- **Why**: the business goal is "able to respond when asked", not "working now", so the *absence*
  of the capability is the domain's failure.

<!-- generated: spec-links — do not edit -->
- **Code**: `script/db_validation/test_liquibase.sh`
- **Tests**: `ChangelogApplyIT`
<!-- /generated -->

#### MDV-I2 · Dialect schema faults are reproduced on a real engine, never a compatibility mode
- **Applies to**: detecting dialect-specific schema-apply faults
- **Rule**: apply the changelog to the real DBMS engine (or its superset container). H2's
  PostgreSQL compatibility mode skips `dbms`-gated blocks, cannot see dialect faults, and is no substitute.
- **Why**: a compatibility mode is a source of false passes; the MySQL `columnDataType` incident
  hid until deployment exactly this way.

<!-- generated: spec-links — do not edit -->
- **Code**: `script/db_validation/test_liquibase.sh`
- **Tests**: `ChangelogApplyIT`
<!-- /generated -->

#### MDV-I3 · A version gap a container cannot reproduce is closed by a static gate
- **Applies to**: Oracle artifacts, the baseline snapshot in particular
- **Rule**: they must pass the 19c gate. The only Oracle that starts locally is a 19c superset
  (23ai/21c), so container execution alone cannot catch 19c incompatibilities.
- **See**: MDV-C3 · MDV-A2 (where the gate is enforced)
- **Why**: green on a superset container does not guarantee green on 19c, and bank Oracle is
  usually 19c in an air gap.

<!-- generated: spec-links — do not edit -->
- **Code**: `script/db_validation/validate_ddl.py` · `script/dump_ddl.py`
- **Tests**: none
<!-- /generated -->

#### MDV-I4 · Red of an unrequested dialect is shown honestly but never blocks the default gate
- **Applies to**: each dialect leg of a verification run
- **Evaluation**: first matching row, top to bottom

| # | Condition | run | report |
|---|---|---|---|
| 1 | the leg's dialect is a deployment target | yes, in the default verification set | yes |
| 2 | the leg is invoked explicitly (by dialect, or "all dialects"), or by `install-test.yml`: PostgreSQL, SQL Server and Oracle replay every night on `main`; PostgreSQL and SQL Server replay on a pull request that changes the changelog | yes | yes, red not hidden: a red night is a failure of `main`, and red on the pull request fails its check |
| 3 | otherwise | no: exclude (today mysql replay; oracle replay on a pull request, which takes 30 to 85 minutes) | — |

- **See**: MDV-A1
- **Why**: we do not pay to keep every dialect green, but on a request "what is red" must show at
  once for the capability to hold. A silent green is false reassurance.

<!-- generated: spec-links — do not edit -->
- **Code**: `script/db_validation/test_liquibase.sh`
- **Tests**: none
<!-- /generated -->

#### MDV-I5 · The harness follows host isolation
- **Applies to**: every harness run
- **Rule**: the dialect DB and the runner connect only inside one isolated compose network, and
  the harness never touches the main project's running containers.
- **Why**: this repo does not run on the host directly, and concurrent runs in a shared worktree
  must not collide.

<!-- generated: spec-links — do not edit -->
- **Code**: `script/db_validation/run_on_oracle.sh` · `script/db_validation/test_liquibase.sh`
- **Tests**: none
<!-- /generated -->

#### MDV-I6 · Silent skip is a data fault; apply success does not mean correct data
- **Applies to**: a changelog that holds a backfill changeset `dbms`-gated to skip silently on non-PG
- **Rule**: "the changelog applied" does not mean "the data was filled correctly there". Neither
  the harness nor its readers take apply-green as data-green.
- **Why**: the silent data loss risk of ADR 0006 §5. The gate is harmless only because today's
  non-PG customers have no such data, not because the structure is safe.

<!-- generated: spec-links — do not edit -->
- **Code**: `script/db_validation/test_liquibase.sh`
- **Tests**: none
<!-- /generated -->

#### MDV-I7 · Behaviour is the same with FKs off, verified continuously
- **Applies to**: deployments with and without DB FKs
- **Rule**: DL-I5 makes the application the single owner of referential integrity; this domain
  verifies it holds.
  - every FK changeset can be switched on or off per deployment; the changelog and air-gap
    baseline paths follow the same switch
  - verification covers FK-present and FK-absent, locked in two standing layers: **(a) behaviour**:
    every build's JVM integration tests check that deleting a parent leaves no orphan child (H2 has
    no FKs); **(b) schema apply**: a standing replay off-leg applies the whole changelog to real
    PostgreSQL without FKs and confirms zero FK constraints
- **See**: MDV-A7 · MDV-A8
- **Why**: ADR 0006 §2.4.1.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-data/src/main/resources/application.yml` · `script/db_validation/test_liquibase.sh` · `script/dump_ddl.py`
- **Tests**: `ChangelogApplyIT` · `EntitySchemaNoForeignKeyTest` · `LiquibaseChangelogTest` · `QuviUserDeletionPurgeIntegrationTest`
<!-- /generated -->

## 4. Contracts

#### MDV-C1 · Dialect replay verification
- **Applies to**: the replay entry point
- **Rule**:
  - input: a dialect (omitted: the default verification set) and an FK dimension
    (`LQIT_FK` on / off / both, default both)
  - meaning: replay to expose schema-apply faults as real engine errors. The FK dimension applies
    the dialect FK-present (empty contexts) and FK-absent (`LIQUIBASE_CONTEXTS=no-fk`), locking that
    the switch works on a real engine (MDV-I7 (b)); the FK-absent leg is standing for pg only
  - output: report per leg; the FK-absent leg's key is `<dialect>/no-fk`
  - when "all dialects" is named, unrequested dialects' red is included honestly (MDV-I4)
- **Why**: a schema fault shows only on a real engine (MDV-I2).

<!-- generated: spec-links — do not edit -->
- **Code**: `script/db_validation/test_liquibase.sh`
- **Tests**: `ChangelogApplyIT`
<!-- /generated -->

#### MDV-C2 · Dialect baseline verification
- **When**: baseline verification is called with a dialect and a `(version/profile)` selector
- **If all**:
  - the baseline made at an install request exists
- **Then**: baseline-apply and report its faults (snapshot drift, rerun conflicts after seeding,
  incompatible post-baseline changesets)
- **Otherwise**: report SKIPPED, not FAIL
- **Why**: before a request, having no baseline is the normal state (MDV-A3).

<!-- generated: spec-links — do not edit -->
- **Code**: `script/db_validation/test_liquibase.sh`
- **Tests**: `ChangelogApplyIT`
<!-- /generated -->

#### MDV-C3 · 19c static gate
- **When**: the 19c gate runs on a DDL file (and a target schema)
- **If any**:
  - the DDL uses 19c-incompatible syntax that the 23ai/21c containers accept
  - dependency order, duplication or structure checks find an ERROR
- **Then**: block the artifact
- **Otherwise**: pass it
- **Why**: passing is a *necessary* condition for 19c compatibility of Oracle artifacts, not a
  sufficient one: the gate is denylist-based.

<!-- generated: spec-links — do not edit -->
- **Code**: `script/db_validation/validate_ddl.py`
- **Tests**: none
<!-- /generated -->

#### MDV-C4 · Real-engine structure verification (Oracle)
- **Applies to**: a DDL file with an image and schema
- **Rule**: run the DDL on a real Oracle container to expose structure, order, typo and constraint
  errors (`ORA-` / `SP2-` / `PLS-`). This is *not* the 19c gate.
- **Why**: the container is a superset, so MDV-I3 falls to the static gate.

<!-- generated: spec-links — do not edit -->
- **Code**: `script/db_validation/run_on_oracle.sh`
- **Tests**: none
<!-- /generated -->

#### MDV-C5 · Agent chain and stores on real engines
- **When**: the agent verification is invoked (explicitly, never in the default set: MDV-I4)
- **If all**:
  - an empty database of PostgreSQL, MySQL, MariaDB, Oracle or MSSQL is up in the isolated network (MDV-I5)
  - the agent's own changelog, a chain separate from the main one, is applied to it
- **Then**: report per engine: the chain applies, applying it again leaves nothing unrun, it creates no FK,
  no server rewrites a stored time by itself (DL-I25; MariaDB with `explicit_defaults_for_timestamp` on and off), and
  the agent's store tests run on that database: conversations, turns, items, participants, instance
  coordination and pending confirmations, including a second instance reading what the first wrote (the
  same tests the build runs on H2, not copies). A run in which no test executed, or all were skipped, is FAIL.
  Engines are reported one by one; a red engine does not stop the others.
- **Otherwise**: nothing runs
- **See**: MDV-I2 (a real engine, never a compatibility mode) · MDV-C1 (the main chain's replay)
- **Why**: the agent's chain and its queries must be vendor-neutral, and H2 cannot show a length, a
  reserved word, a sequence or an `INSERT ... SELECT` limit of another engine; a green that silently ran
  nothing is false reassurance (MDV-I6).

<!-- generated: spec-links — do not edit -->
- **Code**: `docker-compose.agent-it.yml` · `quvi-agent/Dockerfile.test` · `script/integration-test.sh`
- **Tests**: none
<!-- /generated -->

## 5. Intended asymmetries / exceptions (false-positive prevention)

#### MDV-A1 · Non-target dialect legs red or excluded by default is not a defect
- **Applies to**: review of the verification set
- **Rule**: unrequested dialects are known-red on purpose; review does not call them broken tests.
- **See**: MDV-I1 · MDV-I4
- **Why**: the goal is detection on request, not green.

<!-- generated: spec-links — do not edit -->
- **Code**: `script/db_validation/test_liquibase.sh`
- **Tests**: none
<!-- /generated -->

#### MDV-A2 · The 19c gate is mandatory at generation, on demand otherwise
- **When**: the 19c gate or real-engine structure verification would run
- **If all**:
  - the baseline generator is writing an Oracle artifact (the Oracle snapshot)
- **Then**: run the 19c gate there (MDV-I3); on ERROR, block, and generation stops
- **Otherwise**: run only on demand; neither is in standing CI, which is not incompleteness
- **Why**: "a request triggers it" is this domain's essence, but a generated Oracle artifact never
  ships 19c-incompatible.

<!-- generated: spec-links — do not edit -->
- **Code**: `script/db_validation/run_on_oracle.sh` · `script/db_validation/validate_ddl.py` · `script/dump_ddl.py`
- **Tests**: none
<!-- /generated -->

#### MDV-A3 · No baseline artifact in the repo is not a defect
- **Applies to**: baseline artifacts
- **Rule**: a baseline is made at the install version when an install without changelog replay is
  requested. The generator and baseline verification share one place outside the repo (gitignored
  build output).
- **Why**: a committed baseline goes stale with each version bump, and an install from a stale
  snapshot replays almost every later changeset, losing the gain.

<!-- generated: spec-links — do not edit -->
- **Code**: `script/db_validation/test_liquibase.sh` · `script/dump_ddl.py`
- **Tests**: none
<!-- /generated -->

#### MDV-A4 · DDL is one full snapshot per dialect; inserts are one dialect-neutral file
- **Applies to**: baseline artifacts
- **Rule**: DDL is the complete schema at a point, so it cannot accumulate or be truncated; inserts
  are ANSI and cumulative, so they are cut and filtered (ADR 0006 §2.3). Only the inserts look DRY
  from the code, and that is intended.
- **Why**: the two artifacts change in different shapes.

<!-- generated: spec-links — do not edit -->
- **Code**: `script/db_validation/test_liquibase.sh` · `script/dump_ddl.py`
- **Tests**: none
<!-- /generated -->

#### MDV-A5 · A deployed changeset's dialect bug is fixed by baseline or by DL-I15's exception
- **Applies to**: a dialect bug the harness exposes in a deployed changeset
- **Rule**: a dialect that deploys by baseline is answered by the baseline path and the changeset is
  left as it is, though the harness shows it red. A changeset a supported DBMS rejects on an empty
  database may be rewritten in place only under DL-I15's exception (old checksum pinned as the one
  `validCheckSum` value, or a guarded step before it); it is never edited for any other reason. Oracle's empty-database
  install is a supported path (ADR 0006 §7): its red replay is a defect, not known-red.
  `v1.10.2/002` was rewritten in place under `validCheckSum` "any" before DL-I15; it is not a
  precedent for either path.
- **Why**: checksum integrity (DL-I15), and the baseline squashes that changeset into
  pre-baseline, so that dialect's real deployment path never runs it.

<!-- generated: spec-links — do not edit -->
- **Code**: `script/db_validation/test_liquibase.sh`
- **Tests**: none
<!-- /generated -->

#### MDV-A6 · The empty checksum in `changelog_inserts` is a trick
- **Applies to**: `md5sum=''` in `changelog_inserts`
- **Rule**: it is not a mistake: Liquibase recomputes instead of verifying.
- **Why**: it bypasses checksum drift of the hand-generated inserts (ADR 0006 §2.2).

<!-- generated: spec-links — do not edit -->
- **Code**: `script/dump_ddl.py`
- **Tests**: none
<!-- /generated -->

#### MDV-A7 · DB FKs present in some deployments and absent in others is intended
- **Applies to**: intent review of FK presence per deployment (MDV-I7)
- **Rule**: the same code base ships to FK-on deployments and FK-off ones (banks); both are normal.
  Review does not treat "a deployment without FKs" as a defect.
- **Why**: an FK is a defense-in-depth tripwire, not load-bearing.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-data/src/main/resources/application.yml` · `quvi-data/src/main/resources/db/changelog/v2.1.7/001-fk-cascade-to-no-action.xml` · `script/db_validation/test_liquibase.sh` · `script/dump_ddl.py`
- **Tests**: `ChangelogApplyIT` · `LiquibaseChangelogTest`
<!-- /generated -->

#### MDV-A8 · Every enabled FK's delete rule is NO ACTION
- **Applies to**: FKs that are turned on (MDV-I7)
- **Rule**: the earlier `ON DELETE CASCADE` FKs were all converted to NO ACTION (changeset
  `v2.1.7/001-fk-cascade-to-no-action.xml`, 45 drop + re-add), and the baseline generator writes FKs
  to a separate sidecar (`ddl_*_fk.sql`). Neither path (changelog replay, air-gap baseline) has a DB
  cascade actor. Every enabled FK, whatever its earlier rule (`SET NULL`, `RESTRICT` included), is
  NO ACTION; the application clears or deletes children itself.
- **Why**: the application alone owns cascade (DL-I5).

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-data/src/main/resources/db/changelog/v2.1.7/001-fk-cascade-to-no-action.xml` · `script/dump_ddl.py`
- **Tests**: `ChangelogApplyIT`
<!-- /generated -->

## 6. Out of scope

- **Extending runtime *features* per dialect**: this domain is deployment and verification only.
- **Dialect verification of runtime queries**: the harness checks only *schema/migration apply*.
  The main app's runtime native SQL (today one text store file) and JPQL run only in H2 (PG mode)
  integration tests (the agent's stores are the exception: MDV-C5); real-dialect runtime-query
  faults are *not yet* ours (a candidate on request; Open questions).
- **Automatic detection of silent-skip data faults**: MDV-I6 *classifies* it; nothing yet separates
  apply-green from data-green automatically (loud guard; Open questions).
- **The *fix* of a detected fault**: detection is this domain; fix is separate work a request triggers.
- **Keeping every non-target dialect green at all times**: MDV-I4. Not a goal.

## Appendix

### Open questions

Undecided by the owner, or unstarted on purpose because "a request triggers it":

- **Silent-skip loud guard**: signal loudly, apart from apply-green, that a `dbms` gate skipped a
  non-PG backfill (MDV-I6); ADR 0006 §5's "silent data loss risk".
- **Runtime query dialect verification mode**: one pass of the app's runtime queries (JPQL and
  native) on a real dialect engine (today H2 integration tests only).
- **Oracle/MySQL baseline seeding for the web_quvi cross-tracker**: today pg only.
- **Request runbook**: one document for "when dialect X is requested, what to run, in what order".
- **Which spec owns dialect support of the analyzed DB (owner undecided).** This spec covers only
  the dialect of *quvi-data's own metadata DB* (§2's four fault kinds are all about the changelog and the
  app's own queries). Dialect support of the **analyzed DB**, where SQL is written and read back, is
  owned by no spec: the judgment sat in sqlglot (external) and was not ours. Measured approximations break three ways: **(a) parse failure** (the
  gate refuses; honest); **(b) silent misparse** (Db2 `CURRENT DATE` → `CURRENT AS DATE`; Sybase
  ASE lock hint `HOLDLOCK` → alias; the meaning changes with no error); **(c) regeneration produces
  SQL the dialect cannot run** (ASE has no bracket identifiers, yet `"id"` → `[id]`). The candidate
  invariant has §1's shape: a *request* decides which dialects are supported, but **(b) and (c) must
  be reproducible before deployment**, since they are the dialect form of the worst failure in
  `../../README.md`: a plausible wrong answer while everything runs. The parser is now ours
  (`../adr/0115-sql-parsing-moves-in-jvm-dialects-become-ours.md`), so that axis is our asset, and
  per-dialect round-trip locks and the dialect-it container leg catch (b) and (c). Owner undecided: widen
  this spec or found a domain. The per-dialect waiting list is in `db_connection.md` Open questions.

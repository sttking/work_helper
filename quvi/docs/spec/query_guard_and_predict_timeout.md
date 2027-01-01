# Predict-Timeout & Query Guard — Business Intent

> ID prefix: YJ
> Related: ADR [0050](../adr/0050-safe-sql-pool-similarity-blocking.md) (safe-pool similarity replaced the timeout
>   classifier) · [0056](../adr/0056-similarity-backend-by-endpoint-and-remote-serving.md) and
>   [0117](../adr/0117-engine-is-retired-similarity-was-the-last-tenant.md) (where judgment is computed; 0117 also owns
>   the porting condition of YJ-Q044) · [0057](../adr/0057-yaja-similarity-nonparametric-no-gpu-blobstore-ek-only.md)
>   (nonparametric) · [0078](../adr/0078-yaja-similarity-wlgraph-promotion-and-plan-axis-removal.md) (plan axis removed) ·
>   [0079](../adr/0079-yaja-structure-only-judgement-metadata-and-distribution-retired.md) (structure only) ·
>   [0093](../adr/0093-yaja-wlknn-runtime-evidence-verdict.md) and [0130](../adr/0130-yaja-similarity-single-backend.md)
>   (one live model with Verdict) · [0033](../adr/0033-multi-instance-db-consistency-coordination.md) and
>   [0081](../adr/0081-multi-instance-residual-axes-classification-and-epoch-cache.md) (cycle locking) ·
>   [0144](../adr/0144-execution-without-a-person-gets-a-designated-one.md) (who a measurement runs as).

## 1. Purpose / Why

quvi-data turns a user's question into SQL and **runs it on the customer's (bank core) DB**. Some generated SQL takes tens
of seconds to minutes and **holds the DB until it times out**. The **predict-timeout gate** is called once, just
before a generated SQL runs, and stops a heavy query before it reaches the DB: **a guard that protects the operating
DB from runaway queries**. That purpose holds whatever the judging method.

Whether a SQL times out cannot be read from its text: the same SQL splits on data volume, indexes, statistics and
distribution. **Safety is not a property of the SQL but a function of (SQL, data state at that time)**, which fixes
both how this domain judges and how often it refreshes. So the gate **models safety instead of detecting risk**: it
does not ask "how likely is a timeout" but "is this SQL close enough to the set of SQL *measured* safe", and blocks
when it is not. **Query Guard** (nightly autonomous learning) re-verifies and widens that set every night: it tunes blocked SQL into safe
forms, checks that existing items are still safe, and pushes the changed set to the judging side (YJ-Q045). Earlier the
system trained a risk classifier on synthetic (SQL, timed out?) runs; it never learned, because a closed synthetic
training set cannot physically produce risky samples (ADR 0050).

The domain's first driver is the cost asymmetry of its two errors (YJ-Q002): a pass error can bring the DB down, a
block error costs one run.

### Design premises (rationale, not invariants)

1. **Safe samples are observable.** Safely running SQL is common, and a passed query's duration comes free as the
   gate runs. Risky samples need not be synthesized.
2. **Safety carries to the neighbourhood.** SQL close enough to SQL measured safe is likely safe. *What "close"
   means is the domain's real problem* and is open; whether it holds is not yet measured (Open questions).
3. **The neighbourhood must include volume and cardinality — ⚠️ unmet today.** Text shape alone cannot tell apart
   literals whose scan sizes differ by orders of magnitude. The judgment input is one physical SQL and the collection
   that supplied volume and cardinality retired for lack of a model that read it (ADR 0079), so the gate sees
   `WHERE id=7` and `WHERE id=42` as the same in principle. The axis returns together with a model that reads it;
   piling up material first had no measurable value.

Where load or cache state of the moment dominates, nothing here predicts. The spec fixes no representation, model
structure or operating point.

## 2. Vocabulary

### States

| State | Meaning |
|---|---|
| SAFE | In the safe pool: measured safe on its DB Source; the basis set for similarity judgment. Not permanent (YJ-Q019). |
| CANDIDATE | Passed the gate and actually ran once within the threshold; waits for promotion (YJ-Q018). |
| BLOCKED | Blocked by the gate, or measured as a timeout. The tuning work list, and the operator's view of what is being blocked. With a timeout as its latest measurement it is **slow evidence**. |
| unpooled | In no pool: judged PASS but not yet run, or blocked by an infra failure before any judgment (YJ-Q034). |
| REFUSED | In no pool: an enabled Guard Rule refused it at the gate or before a nightly measurement (YJ-Q049). Neither slow evidence nor a basis; a later run after the rule is lifted places it again. |
| PASS / BLOCK | The gate's outcome for one SQL. |
| Verdict PASS / REVIEW / BLOCK | The judging side's advisory. REVIEW means "no familiar neighbour, so no grounds" and the gate folds it to BLOCK. |
| safe / timeout | The safety label of one observation, derived (YJ-Q014). |

### Actions

| Action | Meaning |
|---|---|
| judge | The gate returns PASS or BLOCK for a SQL just before it runs. |
| block | Stop the SQL before it reaches the customer DB; the response carries grounds and a nearest safe form (YJ-Q005). |
| pass | Let the SQL run. |
| measure | Run a SQL on the customer DB under the cap (YJ-Q040) as the owner (YJ-Q030). |
| record | Keep a run's execution time as an observation. |
| place | Put a SQL into a pool state. |
| promote | Move a CANDIDATE into the safe pool after a nightly measurement. |
| revalidate | Measure a SAFE item again to see whether it is still safe. |
| demote | Take an item out of the safe pool; it stops being a basis for similarity judgment. |
| tune | Build a result-equivalent variant of a blocked SQL, verify it by execution, and put a safe form into the safe pool. |
| register | An operator puts a SQL into the safe pool directly, without a measurement. |
| resync | Send the whole pool (SAFE rows and slow evidence) to the judging side. Not training. |
| purge | Delete judgment and observation records past retention. |
| fail | Close a cycle, or one DB Source within a stage, as failed. |
| reject | Refuse a trigger. |
| absorb | Swallow a failure and go on (fail-open). |
| appoint | Make a person the DB Source's owner. |
| recalibrate | Reset the gate rule's constants and the DB Source's threshold to a new score scale. |

### Other terms

- **Pass error**: PASS on a SQL that times out. **Block error**: BLOCK on a normal SQL.
- **Similarity judgment**: how close a SQL is to the safe pool and to measured slow SQL. Input: **one physical SQL**.
  The model, its representation and the threshold are not fixed here (§6).
- **Nightly cycle**: one nightly run of Query Guard's Schedule (YJ-Q045).
- **Minimum count**: the safe-pool size at which blocking starts (YJ-Q025).
- **Owner**: the person whose authority a DB Source's measurements run under (YJ-Q030, YJ-Q046).
- **Threshold**: the DB Source's timeout threshold, an operating setting (YJ-Q014). **Cap**: the time limit a
  measurement run is held to.
- **Harness**: the pre-deployment check of a similarity model (YJ-Q027).
- **Guard Rule**: a declaration on a DB Source that a physical SQL must satisfy, read from its syntax tree and
  independent of similarity (YJ-Q048). It has a **condition**, one line of the rule grammar, and **guidance** (the
  text a block carries to say how to fix the SQL). The condition names an **assertion** (what must hold), a **target**
  (a kind of syntax-tree node), an optional **filter** (which of those nodes, by name), an optional **clause** the
  nodes must lack, and for the counting assertions a comparison with a whole number.

## 3. Invariants

#### YJ-Q002 · The gate runs at a conservative operating point (error-cost asymmetry)
- **Applies to**: the gate's operating point
- **Rule**: the gate minimizes pass errors and accepts some block errors in return. What is measured and where it
  cuts (metrics, operating-point values) are tunables (§6); the asymmetry itself is invariant. It explains nearly
  every conservative choice here: fail-closed (YJ-A2), default off (YJ-A3), the operating point.
- **Why**: a pass error lets a heavy query reach the operating DB and can cause a real outage; a block error costs a
  user one run.

<!-- generated: spec-links — do not edit -->
- **Code**: `QueryGuardGateService#evaluate` · `QueryGuardSettingsResolver#enabledFor`
- **Tests**: `QueryGuardGateServiceTest`
<!-- /generated -->

#### YJ-Q018 · Promotion only by measurement; similarity is never grounds for it
- **Applies to**: every entry into the safe pool
- **Rule**: entry rests on an observed execution time. Passing the gate as similar puts no SQL into the safe pool.
  The one entry without a measurement is register (YJ-Q024; see Open questions on its trust grade).
- **Why**: promoting by similarity pushes the boundary outward each cycle, the outside becomes the new reference, and
  the pool drifts until it blocks nothing: a loop whose grounds are itself. Measurement anchors it to outside fact.

<!-- generated: spec-links — do not edit -->
- **Code**: `QueryGuardPoolCycleService#promoteCandidatesForConnection` · `QueryGuardSqlLifecycleService#injectSafe` · `QueryGuardSqlLifecycleService#promoteToSafe`
- **Tests**: `QueryGuardNightlyGateRejectionTest`
<!-- /generated -->

#### YJ-Q034 · A SQL enters a pool when it is measured, not when it is judged
- **Applies to**: where a SQL sits after the gate
- **Evaluation**: first matching row, top to bottom

| # | Condition | place |
|---|---|---|
| 1 | an infra failure blocked it before any judgment | unpooled (never judged, so not BLOCKED) |
| 2 | the gate judged BLOCK | BLOCKED |
| 3 | judged PASS and no observation yet (not run, the caller abandoned the call, or it ended with no observation per YJ-Q041) | unpooled |
| 4 | it ran and finished within the threshold | CANDIDATE |
| 5 | otherwise | BLOCKED (it ran past the threshold) |

- **Why**: all three pools presuppose a measurement. Placing a SQL as CANDIDATE at judgment would make never-run SQL a
  promotion target, and its only grounds would be similarity, a way around YJ-Q018.

<!-- generated: spec-links — do not edit -->
- **Code**: `FederationQueryExecutor#gateExtraction` · `QueryGuardGateService#evaluate` · `QueryGuardGateService#recordActualOutcome`
- **Tests**: `FederationQueryExecutorGateTest` · `QueryGuardGateServiceTest`
<!-- /generated -->

#### YJ-Q019 · Safety expires: revalidate, and demote on failure
- **When**: the nightly cycle revalidates
- **If all**:
  - the item was revalidated, least recently verified items first (each item has a last safe-verification time)
  - the rerun lost the safe label
- **Then**: demote it
- **Otherwise**: it stays SAFE
- **See**: YJ-Q031 · YJ-Q032 · YJ-Q043
- **Why**: safety is a function of (SQL, data state) and data grows, so yesterday's safety is no guarantee today; the
  safe pool is maintained, not filled once. A fixed consequence (demotion) is what makes this checkable. Cadence and
  sampling are tunables (§6); that demotion happens is not.

<!-- generated: spec-links — do not edit -->
- **Code**: `QueryGuardExecuteService#executeMeasured` · `QueryGuardPoolCycleService#revalidateConnection` · `QueryGuardSqlLifecycleService#demoteOnTimeout`
- **Tests**: `QueryGuardLastSafeVerificationIntegrationTest` · `QueryGuardNightlyDerivedLabelTest`
<!-- /generated -->

#### YJ-Q031 · A verification record is deleted only after a newer one exists
- **When**: the nightly cycle purges
- **If all**:
  - the record is past retention
  - it is not the item's last verification record
- **Then**: purge it
- **Otherwise**: keep it, whatever its age
- **Why**: the last safe-verification time is derived from these records, not stored. Deleting by age alone opens a
  window where the previous verification is gone before the next arrives, which is the normal state when the nightly
  budget is smaller than the pool; verified items would then look never verified, revalidation priority would twist,
  and demotion history would point at deleted records.

<!-- generated: spec-links — do not edit -->
- **Code**: `QueryGuardExecutionRepository#findIdsOlderThanKeepingLatest` · `QueryGuardSqlLifecycleService#purgeExpiredEvents`
- **Tests**: `QueryGuardExecutionPurgeIntegrationTest`
<!-- /generated -->

#### YJ-Q032 · Revalidation starves no item
- **Applies to**: choosing revalidation targets
- **Rule**: "unverified first" is not enough. When unverified items outnumber the nightly budget, their order among
  themselves is stable.
- **Why**: an unstable order picks the same front part every night and the rest are never verified, exactly the shape
  an operator's batch of cold-start registers produces (YJ-Q024). Verified items move back, so a stable order
  advances the cursor. An item the revalidation attempted but could not measure (execution error, no stored SQL,
  gate exclusion) moves back too: only measured items moving back would let items that never yield a measurement
  fill the budget every night and starve the rest.

<!-- generated: spec-links — do not edit -->
- **Code**: `QueryGuardSqlLifecycleService#revalidationSample` · `QueryGuardSqlRepository#findRevalidationSample`
- **Tests**: `QueryGuardRevalidationOrderIntegrationTest`
<!-- /generated -->

#### YJ-Q020 · The unit of judgment is the physical SQL
- **Applies to**: what pools keep and compare
- **Rule**: the SQL actually executed on the DB.
- **Why**: safety belongs to the executed query. The same higher-level expression can unfold into physical SQL of
  different cost, so comparing at the higher level splits judgment from execution.

<!-- generated: spec-links — do not edit -->
- **Code**: `QueryGuardPoolCycleService` · `QueryGuardSqlLifecycleService#sqlHash`
- **Tests**: `AgentSqlQueryGuardTest` · `QueryGuardSqlHashTest`
<!-- /generated -->

#### YJ-Q021 · Tuning preserves the result
- **When**: tuning finds a safe form
- **If all**:
  - the variant returns the same result as the original query
- **Then**: put it into the safe pool (tune)
- **Otherwise**: do not put it in
- **Why**: a variant that changes the result makes SQL that does not answer the question a safety reference, and
  similarity then grows in that direction.

<!-- generated: spec-links — do not edit -->
- **Code**: `QueryGuardPoolCycleService#tuneBlockedForConnection`
- **Tests**: none
<!-- /generated -->

#### YJ-Q025 · Too few safe SQL is not an infra failure: the gate does not intervene
- **When**: the gate judges while the safe pool is below the minimum count (empty included)
- **If all**:
  - the gate infra is working
- **Then**: pass the SQL; do not block it
- **Otherwise**: block (YJ-A2)
- **See**: YJ-Q005 rows 4–5 (which Verdicts this covers)
- **Why**: fail-closed exists to surface broken gate infra as blocking instead of silence. A small pool is not broken
  but has no grounds yet; blocking it would stop every first query on a new DB Source and the product with it. No
  grounds passes, broken infra blocks. Register (YJ-Q024) is what fills a short pool.

<!-- generated: spec-links — do not edit -->
- **Code**: `QueryGuardGateService#evaluate` · `QueryGuardSettingsResolver#minSafePoolSize` · `QueryGuardSqlLifecycleService#countByState`
- **Tests**: `QueryGuardGateServiceTest`
<!-- /generated -->

#### YJ-Q008 · One nightly cycle at a time
- **Applies to**: starting and resuming cycles
- **Rule**:
  - one cycle runs at a time; an overlapping trigger is rejected
  - across instances an in-memory executor (one JVM) is not enough: a scheduled tick's start or resume decision is
    serialized on a single sentinel row (the scheduler lock row) with `SELECT … FOR UPDATE`, and the decision and the
    RUNNING row commit in the same transaction, so the next tick, once unblocked, sees the row and does not start twice
  - rerunning a manual full run is deliberately not serialized (ADR 0033 §5)
- **Why**: a cycle keeps running heavy generated queries on the target DB, so concurrent cycles load the operating DB
  and contaminate measurements.

<!-- generated: spec-links — do not edit -->
- **Code**: `QueryGuardRunService#decideScheduledCycle` · `QueryGuardScheduleDispatcher#tick` · `QueryGuardScheduleService#allocateOrResumeCycle` · `QueryGuardSchedulerLockRepository#acquire`
- **Tests**: `QueryGuardManualCycleOverlapTest` · `QueryGuardResumedCycleStaleSweepTest` · `QueryGuardScheduledCycleDecisionTest`
<!-- /generated -->

#### YJ-Q033 · Lock order of Query Guard coordination
- **Applies to**: every pessimistic lock in Query Guard coordination
- **Rule**: there are two, always in this order — the sentinel row (YJ-Q008) first, then the lease fence row
  (`query-guard` key, which serializes the same start-or-resume decision across instances). Therefore:
  - inside the lock transaction, never call a separate transaction that updates Query Guard rows (one flow on two
    connections deadlocks itself); creating the lease fence row on its own connection first is allowed, because it
    touches no Query Guard row and is done before that row is locked
  - never hold the locks across slow external work; asynchronous cycle execution is dispatched outside them
  - any further pessimistic lock is taken after these two
- **Why**: a fixed order, the sentinel first, is the condition for no deadlock; slow work under the lock piles other
  instances' ticks up waiting for it (ADR 0033).

<!-- generated: spec-links — do not edit -->
- **Code**: `QueryGuardRunService#decideScheduledCycle` · `QueryGuardScheduleDispatcher#dispatch` · `QueryGuardSchedulerLockRepository#acquire`
- **Tests**: `QueryGuardScheduleDispatcherRecoveryTest`
<!-- /generated -->

#### YJ-Q028 · Closing leftover RUNNING cycles at startup
- **When**: an instance starts
- **If all**:
  - the cycle is RUNNING
  - its owner is this instance **or** unrecorded (legacy)
  - it is older than the stale threshold
- **Then**: close the cycle as paused, so the next tick resumes it under the same run; fail its stages that were
  running
- **Otherwise**: leave it
- **Also**: the owner is the instance identifier recorded on the row; where identifiers are unstable across restarts,
  the stale threshold is the backstop. YJ-Q008 serializes the start; this narrows the reach of cleanup.
- **Why**: closing every RUNNING cycle would kill one really running on another instance, in active/active and also in
  an active/standby failover overlap, when the new instance starts before the old one dies (ADR 0033, ADR 0081 D3).
  A failed cycle is not resumed: a new one starts from the first stage and repeats the customer DB measurements of the
  stages already done.

<!-- generated: spec-links — do not edit -->
- **Code**: `InstanceIdProvider` · `QueryGuardRunService#failOrphanedRunningRows` · `QueryGuardScheduleDispatcher#cleanupOrphanedRuns`
- **Tests**: `QueryGuardOrphanCleanupOwnershipTest`
<!-- /generated -->

#### YJ-Q045 · The stages of a nightly cycle
- **Applies to**: one nightly cycle
- **Rule**:
  - stages run in order: revalidate (is the safe pool still safe) → promote (rerun CANDIDATEs, safe ones become SAFE) →
    tune (blocked pool → safe forms, YJ-Q023) → resync (push the changed pool to the judging side) → purge (YJ-Q031)
  - what goes out to the customer DB: decide: only the measurements of revalidation and promotion / also the
    verification runs of tuning
- **Why**: the cycle maintains and widens the safe set (§1). Resync is not training: judgment is nonparametric
  (YJ-Q017).

<!-- generated: spec-links — do not edit -->
- **Code**: `QueryGuardPoolCycleService#tuneBlockedForConnection` · `QueryGuardScheduleService#STEP_NAMES` · `QueryGuardScheduleService#runCycle`
- **Tests**: `QueryGuardRunServiceTest` · `QueryGuardStepRowClosedOnFailureTest`
<!-- /generated -->

#### YJ-Q035 · One target's failure does not stop the night
- **When**: a stage fails for one DB Source
- **Then**: fail that DB Source for that stage and go on with the next DB Source and the next stage
- **Otherwise**: —
- **Why**: one customer DB being down at night is common. Skipping unrelated DB Sources' revalidation with it would
  lose the loop's primary value (YJ-A10) to someone else's trouble; a best-effort batch must not throw away a day's
  data for one failure.

<!-- generated: spec-links — do not edit -->
- **Code**: `QueryGuardPoolCycleService#revalidateConnection` · `QueryGuardScheduleService#runPromoteCandidate` · `QueryGuardScheduleService#runRevalidate`
- **Tests**: `QueryGuardStageConnectionHaltTest`
<!-- /generated -->

#### YJ-Q029 · The gate stands where SQL leaves for a customer DB, and judges against that DB Source
- **When**: a SQL is about to run
- **If all**:
  - it runs on a customer DB, through any feature path (an nl2sql single run, a federation extraction slice, a
    statement a person types in the DB browser editor, a statement the system builds such as a DB browser preview, a
    Column Profile count **or** an Access Rule value read, a stored statement read again, …)
  - it is not exempt. Three categories are exempt and no other: Query Guard's own measurement (the operator's one-off
    measurement and the nightly measurement), a statement that reads no table, **and** a write a person approved
    (SX-C6, or for a Pipeline the definition a System Admin saved, DP-A1)
- **Then**: judge it against the DB Source it will actually run on, never one traced back from the user
- **Otherwise**: do not judge it: a statement that never reaches a customer DB (substrate DuckDB assembly, document
  function statements), or one of the three exemptions, whose reason is stated at the place that exempts it (SX-I12)
- **See**: YJ-Q036 · SX-I12 · SX-C6
- **Why**: the gate guards against the operating DB stalling under a heavy query, not a feature, and the harm is the
  same whether a person, an agent or the system wrote the statement (ADR bvyksr). Placed per feature,
  every new execution path is a silent hole seen only after an incident. Tracing the DB Source back from the user is
  the same error: a Universe that binds several sources would judge against another DB's pool, invisible while
  bindings are 1:1. Query Guard's measurement is exempt because judging it would let the gate block the measurement
  its own judgment rests on; a statement that reads no table holds the DB on no scan; an approved write was approved
  after its person saw its estimated scale (QB-C12), a definition has no plan to judge, and the execution time cap
  still bounds it (ADR ettnq4). That a system-built statement
  resembles nothing in the safe pool and may be blocked often is no ground for exemption: it holds the DB all the same.

<!-- generated: spec-links — do not edit -->
- **Code**: `AccessRuleSourceLocator` · `AgentSqlService` · `AgentWriteService#run` · `ColumnProfileCollectionService` · `DbBrowseService` · `EvalComparisonJudge#executeGold` · `Exemption` · `FederationQueryExecutor#executeShapedStreaming` · `McpDataEndpointService` · `QueryGuardGateService#admit` · `QueryGuardGateService#evaluate` · `TargetTableReader#largest` · `TargetTableReader#rows`
- **Tests**: `AccessRuleSourceLocatorTest` · `AgentSqlQueryGuardTest` · `AgentWriteServiceTest` · `CodeMappingCollectionQueryGuardTest` · `ColumnProfileCollectionQueryGuardTest` · `DbBrowseEditorQueryGateTest` · `DocumentQueryReadQueryGuardTest` · `FederationQueryExecutorGateTest` · `PipelineTargetReadQueryGuardTest` · `QueryGuardGateInsideCallerTransactionIntegrationTest`
<!-- /generated -->

#### YJ-Q036 · Federation extraction has stages
- **Applies to**: the gate on federation extraction
- **Rule**: there is a stage that judges and measures but does not block yet (`observe`) and one that blocks
  (`block`). That stages exist is invariant; which stage applies today is an operating setting, raised by each
  deployment's measurements. There is no stage that does not judge: an extraction statement leaves for a customer
  DB, so it is judged and measured at least (YJ-Q029).
- **Why**: the asymmetry once given for stages (the system writes extraction statements while the pool holds
  agent-written ones) does not hold: agents write extraction statements too, so they are like the pool.

<!-- generated: spec-links — do not edit -->
- **Code**: `FederationQueryExecutor` · `QueryGuardSettingsResolver#federationGateMode`
- **Tests**: `FederationQueryExecutorGateTest`
<!-- /generated -->

#### YJ-Q016 · Measurement integrity: zero is not missing
- **Applies to**: learning diagnostics whose conclusion can be "no signal"
- **Rule**: an empty value or zero distinguishes a real zero from a missing value hidden by an exception. Auxiliary
  fail-open (YJ-A2) is allowed, but a zero result and a missing measurement never share a value.
- **Why**: mixed, a key diagnosis such as "structural signal contributes 0" cannot tell absent signal from absent
  measurement.

<!-- generated: spec-links — do not edit -->
- **Code**: `QueryGuardPoolCycleService#revalidateConnection` · `QueryGuardScheduleService` · `QueryGuardSimilarityBenchService`
- **Tests**: `QueryGuardSimilarityBenchLoadTest` · `QueryGuardStageUnmeasuredCountTest`
<!-- /generated -->

#### YJ-Q017 · The safe pool's authority, and the judging side's volatile cache
- **Applies to**: the safe pool as the judging side holds it
- **Rule**:
  - authority is one place, quvi-data's relational state; the judging side holds a derived cache, never acquires or keeps
    the pool itself, and receives it only through the channel that resends it whole at every change commit
  - the cache is volatile and lost when the judging process restarts. The judgment is nonparametric (ADR 0057): there is no
    trained model binary, so no artifact to keep and no store to pull from; the pool is the model
  - ⚠️ the window between loss and resend opens the gate: a judging side that cannot tell "never received a pool" from
    "received an empty pool" flows into YJ-Q025 after a restart and blocking is silently disabled. **The window does
    not exist when the judging side is the authority's process** (YJ-Q026): it fills from its own authority before the
    first judgment. A placement that moves judgment out of process again brings a contract that closes the window
  - across instances a change commit raises the connection's pool generation in the shared DB, in the same transaction
    as the change; every judging instance polls it and reloads from the authority when it differs from the one it
    last loaded. A change reaches the other instances within one poll interval, not at their next restart
- **Why**: one fact canonical in two places only creates a consistency duty; with a full-resend channel, loss is
  recoverable by resync, not data loss.

<!-- generated: spec-links — do not edit -->
- **Code**: `QueryGuardPoolGenerationService#bump` · `QueryGuardSafePoolResyncService#refreshStaleSafePools` · `QueryGuardSafePoolResyncService#scheduleSafePoolResync` · `SafePoolStore#ensure` · `SimilarityService#replaceSafePool`
- **Tests**: `QueryGuardSafePoolCrossInstanceRefreshIntegrationTest` · `SafePoolStoreTest` · `SimilarityServiceTest`
<!-- /generated -->

#### YJ-Q027 · A similarity model is validated by execution-time rank agreement before deployment
- **Applies to**: every similarity model before it is deployed
- **Rule**:
  - it must show that its similarity-proximity ranking agrees with the real execution-time ranking on a controlled
    test DB
  - the harness is quvi-data's and independent of the model; a changed model structure or representation is measured by
    the same harness
  - the test DB does not imitate operation (not reproducible in development) but is **adversarial**: it plants failure
    types (structure, literal skew, join cost) at the extremes to see whether the ranking breaks
  - a signal axis the harness measures as misaligned degrades to conservative blocking in that deployment (uncertain →
    block)
  - the adversarial battery, its invariants (scale, skew, renaming) and autonomous operating-point calibration are
    settled only by running the harness (Open questions)
- **Why**: air-gap means nobody observes or tunes after deployment, so validation ends before it, and YJ-Q002 demands
  "if you cannot see, err safe". The model is volatile, so what is locked is the gate a model must pass, which makes
  swapping safe.

<!-- generated: spec-links — do not edit -->
- **Code**: `QueryGuardSimilarityBenchService` · `SimilarityService#probe`
- **Tests**: `QueryGuardSimilarityBenchLoadTest`
<!-- /generated -->

#### YJ-Q037 · One live model, and the harness measures that model
- **Applies to**: the live judgment model and the harness
- **Rule**:
  - the live model is one: wlknn, which judges by the nearest class over measured history (fast, slow). There is no
    score-only backend, no setting that chooses between models and no silent fallback to a worse one (ADR 0093, 0130)
  - the harness uses exactly the live model, and judges in the gate's order (YJ-Q005)
  - on the Verdict path the threshold takes no part in judgment, so no threshold sweep exists; the harness states that
    fact instead of reporting a sweep
- **Why**: if Bench held its own model choice, after a live swap the harness would still measure the old model and
  nothing would show it, the quietest way for a harness to lie.

<!-- generated: spec-links — do not edit -->
- **Code**: `SimilarityService` · `WlKnnBackend`
- **Tests**: `QueryGuardSimilarityBenchLoadTest` · `SimilarityServiceTest`
<!-- /generated -->

#### YJ-Q038 · The gate owns the outcome; the judging side advises
- **Applies to**: a judgment that carries a Verdict
- **Rule**:
  - the gate follows the Verdict instead of a score threshold, and owns the final outcome, the minimum-count guard
    (folded REVIEW only), recording and state transitions
  - the judging side receives every SAFE row and the BLOCKED rows that are slow evidence, with their measurements; an
    unmeasured SAFE row is never given an invented fast time
- **See**: YJ-Q005 (outcome by case) · YJ-Q039
- **Why**: a Verdict binds nothing (§2). An invented fast time would be an observation that never happened
  (YJ-Q039).

<!-- generated: spec-links — do not edit -->
- **Code**: `QueryGuardGateService#evaluate` · `QueryGuardSqlLifecycleService#loadSafeEntries`
- **Tests**: `QueryGuardGateServiceTest` · `QueryGuardSqlLifecycleHistoryLoadIntegrationTest`
<!-- /generated -->

#### YJ-Q039 · Operator declarations go both ways and invent no observation
- **Applies to**: what the judging side receives for a row an operator registered (declared fast) or demoted
  (declared slow), both under the same authority
- **Evaluation**: first matching row, top to bottom

| # | Condition | resync |
|---|---|---|
| 1 | the row has a timeout measurement | as slow evidence with the measured time (more specific) |
| 2 | the operator demoted it, with or without a fast measurement | as slow evidence, its duration derived at load from the DB Source's cap (demotion is the later judgment) |
| 3 | otherwise | as SAFE (registered, no timeout measurement), with no invented time (YJ-Q038) |

- **Also**: a declaration is never written as a row of the observation table; the fact lives in the transition
  history and the value sent is derived from it.
- **Why**: refusing a demoted SQL "for lack of a measurement" would make someone throw that heavy query at the customer
  DB once more to confirm it, the very load the guard prevents. Written as an observation it would show a run that
  never happened and, under the retention rule that keeps the latest record per source, never be
  deleted. Without row 2 a SQL once measured fast could never be taken down.

<!-- generated: spec-links — do not edit -->
- **Code**: `QueryGuardSqlLifecycleService#declaredSlowMeasurement` · `QueryGuardSqlLifecycleService#demoteSafe` · `QueryGuardSqlLifecycleService#loadSafeEntries`
- **Tests**: `QueryGuardSimilarityBenchLoadTest` · `QueryGuardSqlLifecycleHistoryLoadIntegrationTest`
<!-- /generated -->

#### YJ-Q040 · Every run on a customer DB uses the same executor and cap
- **Applies to**: nightly revalidation and promotion, and an operator's one-off measurement
- **Rule**:
  - over JDBC every such run goes through the Query Guard-only isolated pool, a JDBC query timeout and the hard-cap watchdog;
    the isolated pool's socket read timeout is the short one; the shared pool carries only a long last-layer one derived
    from the statement cap (longer than the cap, so it never cuts a run the cap would let finish)
  - over BigQuery the cap is the job's limit: the run is one job, cut when it passes the cap, and cancellable like a JDBC
    statement; a job shares no connection with customer queries, so it needs no isolated pool
  - a transport that cannot run a measured run (PROXY, DB-A3) says so in the response and does not pretend
    it was cut
- **Why**: this is where heavy SQL is thrown *on purpose* to see whether it is slow. Through the pool shared with
  customer NL2SQL one run would hold a customer connection up to the statement cap, and the diagnostic tool would cause
  the incident. A short socket timeout on the shared pool would change customer query behaviour.

<!-- generated: spec-links — do not edit -->
- **Code**: `BigQueryService#measure` · `JdbcTemplateResolver` · `QueryGuardExecuteDataSourceFactory` · `QueryGuardExecuteService` · `QueryGuardSimilarityProbeService`
- **Tests**: `QueryGuardBigQueryMeasuredRunTest` · `QueryGuardTrialRunTimeoutObservationTest` · `SocketReadOutlastsStatementCapTest`
<!-- /generated -->

#### YJ-Q041 · A timeout is an observation, whether or not the run finished
- **Applies to**: how a measurement run's end is kept
- **Evaluation**: first matching row, top to bottom

| # | Condition | record |
|---|---|---|
| 1 | a syntax or permission error, a connect or login timeout, or a lock wait timeout | no (it says nothing about speed — the statement never started, or was waiting on a lock) |
| 2 | an operator cancelled it | no (we cut it; the cap did not) |
| 3 | it ran past the cap and finished, **or** the transport (driver, gateway) cut it with an exception | yes, as a timeout ("cannot finish within the cap") |
| 4 | otherwise | yes, its time (it finished within the cap) |

- **Why**: counting cut runs as failures would record only SQL that finished inside the cap as slow, so the slower a
  query the less evidence it leaves, a systematic hole in grounds for a backend that judges by slow history.

<!-- generated: spec-links — do not edit -->
- **Code**: `QueryGuardExecuteService` · `QueryGuardGateService#recordActualOutcome` · `QueryGuardPoolCycleService#revalidateConnection` · `QueryGuardSimilarityProbeService`
- **Tests**: `AgentSqlQueryGuardTest` · `BigQueryMeasureCutAtCapTest` · `FederationQueryExecutorGateTest` · `QueryGuardGateServiceTest` · `QueryGuardNightlyCancelObservationTest` · `QueryGuardTrialRunTimeoutObservationTest`
<!-- /generated -->

#### YJ-Q042 · Slow evidence appearing or vanishing weighs like a safe transition
- **When**: a BLOCKED row's slow-evidence status may change
- **If any**:
  - a measurement attaches to a BLOCKED row
  - a row enters or leaves BLOCKED
- **Then**: resync at once
- **Otherwise**: —
- **Why**: whether a BLOCKED row is sent turns on its latest measurement (and on demotion, YJ-Q039). Without the
  resync a value just measured would not reach judgment until the next nightly resync, so the operator measures and
  nothing happens, and hand-made observations of blocked SQL hide behind that delay.

<!-- generated: spec-links — do not edit -->
- **Code**: `QueryGuardSafePoolResyncService#scheduleSafePoolResync` · `QueryGuardSqlLifecycleService#deleteSqlsAndResync` · `QueryGuardSqlLifecycleService#recordExecution` · `QueryGuardSqlLifecycleService#transition`
- **Tests**: `QueryGuardDeclaredSlowDepartureResyncTest`
<!-- /generated -->

#### YJ-Q030 · Measurements run under the owner's authority
- **When**: a measurement goes out to a customer DB (an operator's one-off measurement, the nightly revalidation and
  promotion)
- **If all**:
  - the DB Source's owner is valid
- **Then**: measure it as the owner
- **Otherwise**: do not measure it, and keep that fact on the pool's status; never run it under another identity
- **See**: YJ-Q046 (who the owner is) · YJ-A1
- **Why**: a measurement returns no rows to a person, so it passes no access shaping, but it still runs as someone;
  with no identity the deployment decides what it can read, regardless of us. With a person as owner, what it reads is
  a subset of what that person already reads, so a growing pool widens no authority.

<!-- generated: spec-links — do not edit -->
- **Code**: `JdbcSubjectSession` · `QueryGuardMeasurementOperator#rejectionFor` · `QueryGuardPoolCycleService#revalidateConnection` · `QueryGuardSimilarityProbeService#trialRun`
- **Tests**: `QueryGuardMeasurementSubjectSwitchTest` · `QueryGuardStageConnectionHaltTest`
<!-- /generated -->

#### YJ-Q046 · The owner is the person who lifted the safe pool above the minimum count
- **Applies to**: the owner of one DB Source (one per DB Source, none per SQL row; never chosen by a person)
- **Evaluation**: first matching row, top to bottom

| # | Condition | appoint |
|---|---|---|
| 1 | a person's register **or** minimum-count change lifts the safe pool above the minimum count (again, after demotion or a minimum-count change took it below) | that person, replacing any earlier owner |
| 2 | a nightly promotion lifts it above the minimum count | keep the current owner (no person crossed it) |
| 3 | otherwise | no change |

- **Why**: this domain has no act of choosing what to read: blocking starts when the safe pool passes the minimum
  count (YJ-Q018, YJ-Q025), not at a switch, so "the person who made this gate work" is already a fact. A chosen setting
  would stand on no fact and, left blank, fall back to running with no identity. Per-row owners would mostly be blank:
  register is the exception path to SAFE without a measurement, and the normal path, nightly promotion, has no person
  at that moment. Replacing on each crossing follows the same nature: the owner names who made the pool what it is now.

<!-- generated: spec-links — do not edit -->
- **Code**: `QueryGuardConnectionSettingService#update` · `QueryGuardMeasurementOperator#observeCrossing` · `QueryGuardSqlLifecycleService#injectSafe`
- **Tests**: `QueryGuardMeasurementOperatorTest`
<!-- /generated -->

## 4. Contracts

#### YJ-Q005 · Gate judgment
- **When**: the gate receives a generated SQL
- **Evaluation**: first matching row, top to bottom

| # | Condition | judge |
|---|---|---|
| 1 | the gate is off | none; the caller proceeds unconstrained |
| 2 | an infra failure that YJ-A2 says blocks | BLOCK |
| 3 | no Verdict (the judging side's history was empty, nothing to judge with) | decide: PASS / apply the score threshold |
| 4 | Verdict REVIEW and the safe pool below the minimum count | PASS (YJ-Q025) |
| 5 | Verdict BLOCK and the safe pool below the minimum count | decide: BLOCK / PASS |
| 6 | Verdict REVIEW **or** BLOCK | BLOCK |
| 7 | otherwise | PASS (Verdict PASS) |

- **Also**: a BLOCK response carries the grounds and **the nearest safe form that passes on this DB Source**.
- **See**: YJ-Q047 (Guard Rules are judged before this table, and its row 1 does not switch them off)
- **Why**: callers are promised that with the gate on and healthy every passed SQL went through risk judgment, and that
  broken gate infra shows as blocking, not silent disablement. The gate's goal is steering, not refusal: the caller
  is an agent writing SQL, and an example of what passes here lets it correct itself, where a bare refusal invites a
  retry of the same SQL. Row 3 under a threshold would block traffic that arrives before any pool, as "unlike".

<!-- generated: spec-links — do not edit -->
- **Code**: `QueryGuardGateService#evaluate` · `WlKnnBackend`
- **Tests**: `AgentSqlQueryGuardTest` · `FederationQueryExecutorGateTest` · `McpDataEndpointServiceTest` · `NearestSafeFormPassesHereTest` · `QueryGuardGateServiceTest`
<!-- /generated -->

#### YJ-Q026 · Similarity is computed in the gate's own process
- **Applies to**: where similarity judgment is computed
- **Rule**:
  - in the same process that runs the gate. It needs only the SQL's structure fingerprint and the safe pool to
    compare it with; the parser that builds the fingerprint lives here (YJ-A7) and the pool's authority is here (YJ-Q017)
  - this placement closes YJ-Q017's restart window
  - the judgment rule and its scale belong to the side that computes judgment; the gate's order of applying a Verdict
    (YJ-Q005) holds wherever that is
- **Why**: judgment once sat across an out-of-process serving boundary because the parser lived there; the parser
  moved here, and no reason to keep the boundary remained. The model has no training artifact (ADR 0057), so nothing
  heavy goes onto the heap.

<!-- generated: spec-links — do not edit -->
- **Code**: `SafePoolStore#ensure` · `SimilarityService#searchTopK` · `WlKnnBackend`
- **Tests**: `SafePoolStoreTest` · `SimilarityServiceTest`
<!-- /generated -->

#### YJ-Q044 · A change in how judgment is computed is a change of score scale
- **When**: the judgment computation changes
- **If any**:
  - the model is replaced
  - the parser that builds the representation is replaced
- **Then**: before deployment, measure whether the score scale moved (as the harness does, YJ-Q027); if it moved,
  recalibrate the gate rule's constants and each DB Source's threshold together. Logic, pool and UI do not change.
- **Otherwise**: —
- **Why**: judgment degrades silently, so only a measurement before deployment shows it (ADR 0117).

<!-- generated: spec-links — do not edit -->
- **Code**: `QueryGuardSimilarityBenchService` · `SafePoolStore` · `WlKnnBackend`
- **Tests**: none
<!-- /generated -->

#### YJ-Q014 · The safety label is a derived view
- **Applies to**: the safety label of every observation
- **Rule**: the stored fact is the execution time; the label is (execution time, the DB Source's threshold at that
  time), computed when queried. The threshold is the operator's knob, and changing it re-derives the labels of past runs.
  A run held to the cap (cut, or kept at the cap value) has no finishing time: the observation records that it was
  capped, and it stays a timeout whatever the threshold.
- **See**: YJ-Q041 · YJ-Q043
- **Why**: the timeout criterion can change in operation, and execution times cannot be recollected at each change.

<!-- generated: spec-links — do not edit -->
- **Code**: `QueryGuardExecuteService#executeMeasured` · `QueryGuardPoolCycleService#promoteCandidatesForConnection` · `QueryGuardSqlLifecycleService#isTimeoutByCurrentThreshold` · `QueryGuardSqlLifecycleService#loadSafeEntries`
- **Tests**: `QueryGuardNightlyDerivedLabelTest` · `QueryGuardSqlLifecycleHistoryLoadIntegrationTest`
<!-- /generated -->

#### YJ-Q043 · Changing the threshold does not recompute pool membership
- **When**: an operator changes a DB Source's threshold
- **Then**: do not demote SAFE items on the spot; each is judged by the new threshold at its next revalidation
  (YJ-Q019). Labels are re-derived at once (YJ-Q014) and judgments from that moment use the new threshold.
- **Otherwise**: —
- **Why**: a label interprets an observation and is cheap to re-derive; membership is set state, so recomputing it
  is a mass transition. One touch of the threshold would demote thousands at once and swing the reference set, and
  undoing it would swing it again; demotion is safer through revalidation, the controlled path.

<!-- generated: spec-links — do not edit -->
- **Code**: `QueryGuardSettingsResolver#executeTimeoutMsFor` · `QueryGuardSqlLifecycleService#loadSafeEntries` · `QueryGuardSqlQueryService`
- **Tests**: `QueryGuardSafePoolCrossInstanceRefreshIntegrationTest` · `QueryGuardSqlLifecycleHistoryLoadIntegrationTest`
<!-- /generated -->

#### YJ-Q023 · The nightly tuning loop
- **When**: the nightly cycle tunes a SQL from the blocked pool
- **If all**:
  - an equivalence judge exists (YJ-Q021)
  - tuning finds a result-equivalent variant that verifies safe by execution
- **Then**: tune: put that form into the safe pool
- **Otherwise**: the SQL stays BLOCKED for the next cycle and for human review. Without an equivalence judge the tuning
  stage only counts its targets and builds no variant, and register (YJ-Q024) is the only way out.
- **Why**: tuning success is not guaranteed, and a failure is not a system failure; it means the query stays blocked
  (YJ-A11). Admitting variants without the judge would do exactly what YJ-Q021 forbids.

<!-- generated: spec-links — do not edit -->
- **Code**: `QueryGuardPoolCycleService#tuneBlockedForConnection`
- **Tests**: none
<!-- /generated -->

#### YJ-Q024 · Direct register: escape hatch and cold-start seed
- **Applies to**: operators
- **Rule**:
  - an operator on the Query Guard screens, including one who cancels a running measurement, is a Universe Admin or a
    System Admin; a measurement targets a DB Source rather than a Universe, and every Query Guard operator endpoint
    (read, write and any added later) is floored at the same two roles. The operator tools reach the same operations with a read
    tool and a confirmation card (MSF-C16), loaded for those two roles only and judged again on the press
  - an operator can register a SQL into the safe pool without waiting for tuning
  - blocked SQL and its tuning attempts are visible to operators
  - the path serves as (a) the **escape hatch** through which a skilled DBA puts in a safe form when tuning keeps
    failing, and (b) the **cold-start seed** that fills an empty pool (a new DB Source, after porting a pool)
- **See**: Open questions (trust grade of registers)
- **Why**: without it a tuning failure is a permanent block, the block error accepted under YJ-Q002 loses its escape
  hatch, and a new DB Source has no starting point for grounds.

<!-- generated: spec-links — do not edit -->
- **Code**: `QueryGuardPoolController` · `QueryGuardSqlLifecycleService#injectSafe` · `QueryGuardSqlLifecycleService#injectSafeBulk` · `QueryGuardSqlQueryService`
- **Tests**: `QueryGuardButtonsTest` · `QueryGuardInjectionReadOnlyGuardTest`
<!-- /generated -->

#### YJ-Q047 · Guard Rules are judged before similarity, whether or not the gate is on
- **When**: a SQL is about to run on a DB Source that has an enabled Guard Rule
- **Evaluation**: first matching row, top to bottom

| # | Condition | judge |
|---|---|---|
| 1 | the SQL is one of YJ-Q029's three exempt categories | not judged by Guard Rules; YJ-Q005 alone applies |
| 2 | the parser cannot read the SQL | BLOCK: a rule that cannot be checked is not assumed met (YJ-A2) |
| 3 | an enabled Guard Rule is violated | BLOCK, with the rule that fired and its guidance as the grounds, in either federation stage (`observe` too, YJ-Q036); similarity is not consulted |
| 4 | otherwise | YJ-Q005 judges, its row 1 included: with the gate off nothing further intervenes |

- **See**: YJ-Q005 · YJ-Q029 · YJ-Q036 · YJ-A2 · YJ-A3
- **Also**: when the rules cannot be read at all, the SQL is blocked as an infra failure (YJ-A2)
- **Why**: a Guard Rule is deterministic and needs no pool or model, so a requirement on the shape of SQL must hold
  whether or not similarity judgment is on. Judged first, a small safe pool (YJ-Q025) or a PASS Verdict cannot let a
  violating SQL through, and YJ-Q005's rows keep their numbers. The `observe` stage exists to measure where similarity would cut before it blocks; a rule
  has nothing to measure, so observing it would only let a refused SQL reach the customer DB.

<!-- generated: spec-links — do not edit -->
- **Code**: `QueryGuardGateService#evaluate` · `QueryGuardGateService#refuseByRule` · `QueryGuardRuleService#check`
- **Tests**: `GuardRuleGateTest`
<!-- /generated -->

#### YJ-Q048 · A Guard Rule is one line of a grammar over the syntax tree, in words the product defines
- **Applies to**: what a Guard Rule says, how it is read and where it is kept
- **Rule**:
  - it is judged on the physical SQL after names are substituted, read by the one dialect-aware parser (YJ-A7), never
    on text. A hint is a node of that tree like any other
  - the condition is written as one line, `<assertion> <target> [<filter>] [without <clause>] [<comparison> <N>]`,
    for example `count hint PARALLEL <= 2`, `arg hint PARALLEL <= 2`, `forbid table ORDERS without where`,
    `forbid join without on`, `depth subquery <= 3`
  - the **assertion** is one of: `forbid` (none may be there), `require` (at least one), `count` (how many in one
    statement), `arg` (each numeric argument of a hint or a function), `depth` (how deep nodes of the same condition
    nest). `count`, `arg` and `depth` take a comparison (`<=`, `<`, `=`, `>=`, `>`) with a whole number; `forbid`
    and `require` take none; `arg` needs a filter
  - the **target** is a kind of node from the product's list: hints, function calls, tables and columns, which a
    **filter** narrows by name (a comma list, case-insensitive, `*` matching any run of characters, in any letters
    such as Korean; a name with a schema, `SCOTT.ORDERS`, is for tables only and matches a table written with that
    schema), and the
    structural kinds of a query (join, subquery, SELECT, WITH and its CTEs, UNION, INTERSECT, EXCEPT, WHERE, GROUP BY,
    HAVING, ORDER BY, row limit, DISTINCT, window, CONNECT BY, `*`, LATERAL, PIVOT, EXISTS, CASE), which take no filter
  - `without <clause>` keeps only the nodes for which neither the node itself nor the query block it sits in carries
    that clause (WHERE, ON or USING, GROUP BY, HAVING, ORDER BY, row limit). It is how a rule speaks of a node and
    what goes with it, such as a table read with no condition or a join with no join condition. For `on`, a WHERE in
    the query block also counts, because a comma join (`FROM a, b WHERE a.id = b.id`) carries its join condition
    there
  - a line the grammar cannot read, or a word, filter or combination outside the product's list, is refused on save
    with what is wrong and never stored. The same condition is kept as one text whatever case and spacing it was
    written in. Adding a word to the list adds no schema
  - rules are kept per DB Source (YJ-A4). The set is empty by default, and a DB Source with none behaves as before
- **See**: DB-C11 (a statement rule refuses a kind of written statement on the text before names are substituted; a
  Guard Rule judges the physical SQL after, and the two are separate layers)
- **Why**: a requirement on how SQL may be written varies by deployment (which hints, how many joins, which tables
  need a condition), and one rule written in code per requirement is a release per requirement. A fixed menu of a
  few targets and assertions could not say what a DBA asks most, a node and what goes with it, so the operator writes
  a line. A free-form expression (a pattern over the text, a script) would have no bound, would match comments and
  literals, and could not be refused on save. A small grammar over the tree keeps both: the operator writes the rule,
  and the product owns the words it is written in, as with DB-C11.

<!-- generated: spec-links — do not edit -->
- **Code**: `GuardRule` · `GuardRuleCondition#parse` · `GuardRules#check`
- **Tests**: `GuardRulesTest` · `QueryGuardRuleSaveTest` · `QueryGuardRulesCardTest`
<!-- /generated -->

#### YJ-Q049 · A SQL that breaks a Guard Rule is neither slow evidence nor a safe form
- **Applies to**: pools, tuning, revalidation and the guidance a block carries
- **Evaluation**: first matching row, top to bottom

| # | Condition | place |
|---|---|---|
| 1 | the gate blocked a SQL for a Guard Rule violation | place it in no pool (REFUSED if it was new or not yet measured; a SAFE or BLOCKED item waits for row 3); the refusal is recorded with the rule that fired, apart from blocks for similarity. |
| 2 | tune builds a variant, a block looks for its nearest safe form, **or** an operator registers a SQL, and that form breaks an enabled Guard Rule | do not put it in the pool and do not offer it; a register is refused with the rule's message |
| 3 | the nightly measurement picks a SAFE or CANDIDATE item that breaks an enabled Guard Rule | do not measure it; place it as REFUSED (out of every pool), recorded as a rule violation and not as a timeout |
| 4 | otherwise | as YJ-Q019, YJ-Q021, YJ-Q023 and YJ-Q034 say |

- **See**: YJ-Q041 · YJ-A11
- **Why**: a violation says nothing about speed. Placed as BLOCKED or counted as slow evidence it would enter the
  tuning work list and the threshold's evidence as if it were a slow run. A safe form the rules refuse would send the
  caller into a second block, against YJ-Q005's purpose of steering the caller to a SQL that passes.

<!-- generated: spec-links — do not edit -->
- **Code**: `QueryGuardGateService#refuseByRule` · `QueryGuardGateService#withinRules` · `QueryGuardPoolCycleService#gate` · `QueryGuardSqlLifecycleService#refuseOnRuleViolation` · `QueryGuardSqlLifecycleService#ruleRefusal`
- **Tests**: `AgentSqlQueryGuardTest` · `GuardRuleGateTest` · `GuardRulePoolPlacementTest` · `McpDataEndpointServiceTest`
<!-- /generated -->

#### YJ-Q050 · Who changes Guard Rules, and through which doors
- **Applies to**: writing a DB Source's Guard Rules
- **Rule**:
  - the Query Guard screen's Rules tab and a confirmation card are two doors on one core path (UX-I20). The
    card is an area of the Resources setting pair (UX-C3), so no tool is added (UX-I5)
  - a person can try a rule on a SQL they type without saving it. The answer names the rules the SQL breaks and their
    guidance, and nothing runs on the customer DB
  - a person can read a condition alone, before there is any SQL, without saving it: the answer is the text it would be
    stored as and its parts, or, when it does not read, the kind of mistake and the words it concerns. The agent does it
    with the test `parseRule` of area `queryGuard`
  - a change applies from the next statement
  - who writes: a Universe Admin or a System Admin, the floor of every Query Guard operator endpoint (YJ-Q024), on
    the DB Sources bound to the Universe they stand in
- **Why**: one core path gives both doors the same answer. Who may write a rule follows every other Query Guard
  operation (YJ-Q024), so the screen has one role floor.

<!-- generated: spec-links — do not edit -->
- **Code**: `QueryGuardRuleController` · `QueryGuardRuleService` · `QueryGuardRules` · `QueryGuardSettingArea#test`
- **Tests**: `QueryGuardParseRuleTest` · `QueryGuardRuleSaveTest` · `QueryGuardRulesCardTest` · `QueryGuardRulesStayInTheUniverseTest`
<!-- /generated -->

## 5. Intended asymmetries

#### YJ-A1 · One owner per DB Source, though many people fill its pool
- **Applies to**: the owner (YJ-Q030)
- **Rule**: SQL I put in can be measured under someone else's authority.
- **Why**: the owner answers "whose authority does this pool's measurement run under", not "who wrote this
  statement". Per-row owners would leave every nightly promotion blank.

<!-- generated: spec-links — do not edit -->
- **Code**: `QueryGuardConnectionSetting` · `QueryGuardMeasurementOperator#operatorOf` · `QueryGuardPoolCycleService#promoteCandidatesForConnection`
- **Tests**: `QueryGuardMeasurementOperatorTest`
<!-- /generated -->

#### YJ-A2 · The gate fails closed; the nightly batch and auxiliary paths fail open
- **Applies to**: a failure inside this domain
- **Evaluation**: first matching row, top to bottom

| # | Condition | block | absorb |
|---|---|---|---|
| 1 | the gate cannot build the judgment input (the structure fingerprint) | yes | no |
| 2 | the gate's similarity call **or** the judgment record fails | yes | no |
| 3 | an auxiliary signal that is not a judgment input fails to collect (e.g., WHERE decomposition) | no | yes, as a miss; judgment is unaffected |
| 4 | a nightly step fails (recording, revalidation, tuning, variant generation, collection) | no | yes, skip that item and continue |
| 5 | otherwise | yes (any other gate infra failure, e.g., log write) | no |

- **See**: YJ-Q025 (no grounds is not a failure and does not block)
- **Why**: a silent fail-open on live queries is invisible to operators and leaves infra broken (YJ-Q002). The batch
  is best-effort: one item must not stop the cycle or discard the day's data. Failing closed covers judgment itself
  only: blocking user queries over a signal judgment never uses inverts the gate against the availability it
  protects, and a signal structurally impossible on a DB Source (delegated execution cannot send sampling SQL) would
  block that DB Source forever with no way out for the caller.

<!-- generated: spec-links — do not edit -->
- **Code**: `QueryGuardGateService#evaluate` · `QueryGuardPoolCycleService#revalidateConnection` · `SimilarityService`
- **Tests**: `QueryGuardGateServiceTest` · `SimilarityServiceTest`
<!-- /generated -->

#### YJ-A3 · The gate shipping off by default is current wiring, not an invariant
- **Applies to**: the gate's default
- **Rule**: intent review does not flag "off by default".
- **Why**: it is the wiring of a stage where learning is unverified; when to turn it on depends on validation (Open
  questions).

<!-- generated: spec-links — do not edit -->
- **Code**: `QueryGuardGateService#evaluate` · `QueryGuardSettingsResolver#enabledFor` · `quvi-data/src/main/resources/application.yml`
- **Tests**: none
<!-- /generated -->

#### YJ-A4 · Query Guard tables stay on the DB Source axis, not Universe
- **Applies to**: SQL pools, per-DB Source settings, Schedule runs, pool generations and Guard Rules
- **Rule**: while other tables move their scope axis from DB Source to Universe, these stay per DB Source. Which
  pools a user sees is a separate question: a Universe binding several sources reads those sources' pools; the
  tables' axis does not move.
- **Why**: their rows are execution facts ("this physical SQL took this long on this DB"); statements bind to a
  dialect and performance to a server. A Universe-wide pool would mix sources and make similarity meaningless: the
  data-model form of YJ-Q020. A Guard Rule says what SQL a DB Source accepts, so per Universe the same statement
  would pass or fail by where it came from. Stated here because a sweep for the Universe move sees these tables as
  exceptions.

<!-- generated: spec-links — do not edit -->
- **Code**: `QueryGuardConnectionSetting` · `QueryGuardPoolController` · `QueryGuardRun` · `QueryGuardSql`
- **Tests**: `UniverseAnchorCoverageTest`
<!-- /generated -->

#### YJ-A5 · The cycle's cron schedule is an operating decision
- **Applies to**: cron, time window and retry cadence of the nightly cycle
- **Rule**: not fixed here; this spec promises only one cycle at a time (YJ-Q008) and what is learned.
- **Why**: `proxy.md` §6 already settles these as operations.

<!-- generated: spec-links — do not edit -->
- **Code**: `QueryGuardScheduleDispatcher` · `quvi-data/src/main/resources/application.yml`
- **Tests**: none
<!-- /generated -->

#### YJ-A6 · The gate writes nothing to the customer DB
- **Applies to**: gate infra
- **Rule**: judgment reads SQL structure only and takes no execution plan (ADR 0078), so gate infra has no customer-DB
  write and `mcp_client.md` I7 (never write through SQL) holds with no Query Guard exception.
- **Why**: Oracle `EXPLAIN PLAN … FOR` once inserted into `PLAN_TABLE`, and this spec owned that one exception
  ("diagnostic write outside the data plane"). Stated here so that someone seeing EXPLAIN traces in code does not
  raise the exception again.

<!-- generated: spec-links — do not edit -->
- **Code**: `GateRules#prepare` · `QueryGuardGateService#evaluate` · `SqlFeatures`
- **Tests**: none
<!-- /generated -->

#### YJ-A7 · SQL meaning is read only by the dialect-aware parser
- **Applies to**: every point where Query Guard reads SQL: building the judgment representation (structure fingerprint),
  generating equivalent variants (YJ-Q021), WHERE decomposition for selectivity
- **Rule**: all use that one parser (aligned with `proxy.md` §6); no regex or lightweight parser reads SQL meaning.
  The ban is on the kind of parser, not the process it lives in. Failures follow YJ-A2.
- **Why**: such parsers are blind to set operations, double quotes, backticks and dialect escapes, and can produce
  silent valid-but-wrong output that passes judgment.

<!-- generated: spec-links — do not edit -->
- **Code**: `Breakers#countUnary` · `GateRules#prepare` · `WlKnnBackend#build`
- **Tests**: `SimilarityServiceTest` · `UnaryWrapTest`
<!-- /generated -->

#### YJ-A8 · Promotion needs a measurement, blocking needs only similarity
- **Applies to**: the strength of grounds by direction
- **Rule**: entry to the safe pool needs an observed run (YJ-Q018); a block uses similarity alone. Cheap grounds may
  block; cheap grounds may not pass.
- **Why**: a direct consequence of YJ-Q002: a wrong promotion makes a risky SQL safe for good and leads to an
  outage, a wrong block is one inconvenience.

<!-- generated: spec-links — do not edit -->
- **Code**: `QueryGuardGateService#evaluate` · `QueryGuardPoolCycleService#promoteCandidatesForConnection` · `QueryGuardSqlLifecycleService#promoteToSafe`
- **Tests**: `QueryGuardGateServiceTest`
<!-- /generated -->

#### YJ-A9 · The safe pool does not only grow
- **Applies to**: the safe pool's size
- **Rule**: items lose standing (YJ-Q019). Intent review does not flag a shrinking "verified" set.
- **Why**: shrinking is the normal consequence of safety being a function of (SQL, data state).

<!-- generated: spec-links — do not edit -->
- **Code**: `QueryGuardPoolCycleService#revalidateConnection` · `QueryGuardSqlLifecycleService#demoteOnTimeout`
- **Tests**: `QueryGuardNightlyGateRejectionTest`
<!-- /generated -->

#### YJ-A10 · The nightly loop's primary value is revalidation, not tuning
- **Applies to**: reading the nightly loop's health
- **Rule**: tuning is secondary; the gate works with zero tuning successes (YJ-Q023). Tuning success rate is not a
  system health metric.
- **Why**: revalidation is what keeps the safe pool's safety current (YJ-Q019); the gate does not need tuning.

<!-- generated: spec-links — do not edit -->
- **Code**: `QueryGuardPoolCycleService#tuneBlockedForConnection` · `QueryGuardScheduleService`
- **Tests**: none
<!-- /generated -->

#### YJ-A11 · A blocked SQL may stay blocked forever
- **Applies to**: a SQL whose tuning keeps failing and that nobody touches
- **Rule**: it keeps being blocked. Intent review does not flag it as a defect.
- **Why**: it is the price the error-cost asymmetry (YJ-Q002) accepts, and register (YJ-Q024) is its escape hatch.

<!-- generated: spec-links — do not edit -->
- **Code**: `QueryGuardPoolCycleService#tuneBlockedForConnection` · `QueryGuardSqlLifecycleService#purgeExpiredEvents`
- **Tests**: none
<!-- /generated -->

#### YJ-A12 · The gate is a gatekeeper, not a detector: a first timeout is not a defect
- **Applies to**: a timeout in a deployment with the gate on
- **Rule**:
  - the only grounds are resemblance to measured history, so a slow *new kind of failure* that resembles safe history
    passes, and only after it times out does its measurement enter history and block what follows. The gate reduces
    repeats, not first occurrences
  - a timeout alone is not a gate defect; **the same SQL timing out a second time** is. Whether near variants are also
    blocked is the model's matter (§6)
  - protection is a function of history, so a new DB Source is weakest: with empty history there is no Verdict and
    the gate passes (YJ-Q005), and while the safe pool is below the minimum count groundless blocks are lifted.
    Register (YJ-Q024) also narrows this window, since empty history empties what can be blocked too
- **Why**: the misreading runs one way: reading "the guard was on and the DB stalled" as a fault and tightening the
  threshold adds block errors to remove the first occurrence YJ-Q002 accepted. The opposite side (a blocked SQL can
  stay blocked) is already YJ-A11.

<!-- generated: spec-links — do not edit -->
- **Code**: `QueryGuardGateService#recordActualOutcome` · `QueryGuardSqlLifecycleService#loadSafeEntries` · `QueryGuardSqlLifecycleService#recordExecution`
- **Tests**: `QueryGuardGateServiceTest` · `QueryGuardSafeTimeoutResyncTest` · `WlKnnJudgementTest`
<!-- /generated -->

#### YJ-A13 · Similarity judgment needs no LLM
- **Applies to**: similarity judgment
- **Rule**: the similarity is the conclusion; no LLM confirms it. This is an exception to quvi-data's retrieval principle
  (retrieval narrows candidates, the LLM decides; ADR 0159 exception (b)).
- **Why**: the SQL is already the product of the context, so no conversation context re-enters the comparison, and
  structure has a scale, which our fingerprint model guarantees.

<!-- generated: spec-links — do not edit -->
- **Code**: `GateRules` · `SimilarityService` · `WlKnnBackend`
- **Tests**: none
<!-- /generated -->

#### YJ-A14 · The fingerprint keeps identifier names and drops literal values
- **Applies to**: the structure fingerprint this domain's similarity reads
- **Rule**: identifier names, aliases included, stay in the fingerprint; literal values do not.
- **Why**: names and aliases carry cost (which table, which join), so folding them would make different costs look
  alike. Literal values are covered by measured history on the value axis; keeping them would only split one shape
  into many.

<!-- generated: spec-links — do not edit -->
- **Code**: `GateRules#prepare` · `WlFingerprint`
- **Tests**: `WlFingerprintTest`
<!-- /generated -->

## 6. Out of scope

- **Values of metrics and the operating point**: metric choice (Recall@FPR5%/FP1% and the like) and the block threshold are
  tunables; only the asymmetry (YJ-Q002) is fixed. The threshold is an **initial value, not a measured one**: the block
  error rate cannot come from logs (blocked queries never run), so setting it from data needs an observation design first.
- **Timeout threshold in seconds**: a per-DB Source setting; only that labels derive from it (YJ-Q014) is spec.
- **Similarity model structure, representation and training**: research and implementation. The spec owns its
  promotion rule (YJ-Q018); what the representation should contain is only premise 3 (§1).
- **Execution plans are not a judgment input (decided)**: no plan enters the representation in any form (ADR 0078).
  Requiring one ties judgment to the deployment (permissions, diagnostic tables, temp space, dialect), and on Oracle
  collecting it is a customer-DB write; plan-fused and structure-only representations did not differ in search
  quality on Bench.
- **No volume or cardinality collection (decided)**: the nightly collection of table statistics and distribution models
  retired (ADR 0079): no model read it (judgment scores were the same with it on or off), while connecting to customer
  DBs nightly for statistics and row samples was a real cost. The axis returns **with a model that reads it**, which
  then decides the collection's form: the order is model before material, not giving the axis up.
- **Choices of model closed by ADRs**: GPU-class models (not adopted, ADR 0057), a shared object store (Query Guard uses none,
  ADR 0057), a parametric model (none, ADR 0057), several selectable backends (one, ADR 0130), risky-sample collection
  (unneeded, ADR 0050), retrying (kept, ADR 0050).
- **Revalidation cadence and scope**: full rerun each cycle, sampling, or exemption by safe history are tunables; only
  the duty (YJ-Q019) is fixed.
- **Schema and table renaming when porting a pool to another deployment**: the porting operator's job; the system
  does not map identifiers. After porting, items count as safe only after measurement on the target DB Source (YJ-Q018).

## Appendix

### Open questions

- **YJ-Q005 row 3: with no Verdict, PASS or the score threshold?** "PASS": no Verdict means no material to judge, and
  a threshold would block traffic that arrives before any pool (ADR 0130). "Threshold": the gate's order is stated as
  "the Verdict if present, otherwise the threshold", the order the harness also follows (YJ-Q026, YJ-Q037). Today the
  code passes and only records the threshold.
- **YJ-Q005 row 5: does a small safe pool lift an evidence-backed BLOCK?** "BLOCK": the minimum-count guard applies only
  to a folded REVIEW (the Verdict definition and YJ-Q038), since slow evidence is no less real in a small pool. "PASS":
  YJ-Q025 reads as "the gate does not intervene below the minimum count" for any judgment. Today the code blocks.
- **YJ-Q027: does a misaligned axis turn the deployment's gate into conservative blocking by itself?** "Yes": the
  harness's per-axis misalignment is recorded for the deployment and the gate blocks on that axis when uncertain.
  "No": a person reads the misalignment from the harness result, and the rule is a check a model must pass by hand
  before deployment. Today a misaligned axis is read by a person and is not enforced.
- **YJ-Q045: does tuning run on the customer DB?** The cycle definition says only revalidation and promotion
  measurements go out, and YJ-Q030 lists only those as owner-authority runs; YJ-Q023 says tuning verifies variants by
  execution. Today tuning builds no variants (no equivalence judge), so nothing of tuning goes out.
- **Reviving the volume and cardinality axis**: judgment sees structure only and cannot tell a whale query that
  differs only in a literal (premise 3). A model that reads the axis comes first, and it decides what statistics, at
  what resolution and when. Nothing says the earlier form (table statistics × product of univariate sketches) is the
  answer; it was never used in a judgment.
- **Operating point**: for the similarity threshold only "conservative toward passing at first" is set; the value and any
  per-DB Source difference are open. The gate has never been deployed to a customer, so a block error is no regression
  of an existing capability, which justifies the conservative start. But "revisit after deployment" assumes
  observability, and air-gapped operation cannot observe or tune it (block error rate is not in logs, §6). So it is
  **fixed-conservative for good** or **self-calibrating in place** (shipped code calibrates from local (similarity,
  execution time)), the latter validated with the harness (YJ-Q027) before deployment. Which is open.
- **Revalidation policy**: full rerun, sampling or exemption (YJ-Q019's duty is fixed, the policy is not). The night is
  finite and the pool grows, so full reruns will outgrow it. Any policy needs each item's last verification time and
  history, so those are kept before the choice.
- **Trust grade by promotion source**: whether registered items (YJ-Q024) rank with nightly-promoted ones, and whether
  they are revalidated (YJ-Q019). Registers have no measurement yet; equal grade loosens YJ-Q018's anchor for them.
- **Cold-start seed beyond register**: register is the default seed (YJ-Q024). Open is automatic seeding: the Gold
  test set is per DB Source, reviewed and run on the real DB, but its execution time is not measured or kept
  (`eval_infrastructure.md`), so it cannot ground promotion (YJ-Q018) as is. Whether to close that gap is open.
- **Gold test set vs safe pool**: separate sets with one-way promotion between them, or unrelated. Both become per-DB
  Source SQL sets with promotion workflows, so operators need their roles told apart.
- **When the gate is turned on by default**: what must be validated first (YJ-A3).
- **Label reproducibility**: whether outputs record the threshold that judgment consumed, for revalidation and model
  comparison (YJ-Q014, the "moving goalposts" problem).
- **Accepting whale queries that structure-only judgment passes**: structurally equal queries differing only in a
  literal (`WHERE id=7` vs a safe `WHERE id=42`) blur into safe neighbours in **every deployment** and pass, a standing
  pass error, the costliest kind (YJ-Q002). Accept it, or keep the gate off until the axis returns. The harness
  (YJ-Q027) quantifies this blindness on adversarial DBs.
- **Observing blocked SQL**: the block error rate is not in logs (§6), so setting the operating point from data needs a
  separate design that reruns blocked SQL *as is* at night. Build that, or accept wrong blocks under YJ-Q002, is open.
  Tuning into the safe pool is a different matter and stands on the equivalence judge (YJ-Q021, YJ-Q023). Today there
  is only the operator's one-off measurement: chosen rows, rerun only on request, so not a sample;
  until automatic observation exists, the source of a measurement records that it was hand-made.

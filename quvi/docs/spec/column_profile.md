# Column Profile — Business Intent

> ID prefix: CP
> Related: `decoding_rule.md` (the first consumer) · `code_mapping.md` (the collection machinery this shares) ·
>   `query_guard_and_predict_timeout.md` (volume and cardinality, not collected until a model reads them) ·
>   ADR `0144` (designated person).

## 1. Purpose / Why

Linking an agent to a DB keeps needing the same facts about columns: which values a column holds, how many distinct
ones, how many are null. Decoding Rules need the value list, a check before execution would need it, Query Guard
could need cardinality. Collecting them separately per feature would connect to the customer DB once per feature for
the same facts. Column Profile is the one place those observations live. It is also a lesson already paid for: a
nightly statistics collection nobody read was retired as pure cost (ADR 0079), so **a column is profiled only when a
consumer asks for it, and only for what that consumer reads**.

## 2. Vocabulary

### States

| State | Meaning |
|---|---|
| required | A consumer on active main names the column (CP-I2). |
| collected / failed / not yet collected | The status of the profile's last collection; the last run only. |
| complete / incomplete | Whether the profile holds every distinct non-null value of the column (CP-I4). |

### Actions

| Action | Meaning |
|---|---|
| collect | Run the profiling statement under the profile's Operator and replace its measures and values. |
| fail | End a collection as failed, keeping the previous measures and values and recording why. |
| drop | Delete a profile and its values. |
| cap | Keep only the most frequent values and mark the profile incomplete. |
| reject | Refuse a request with an explicit error, writing nothing. |

### Other terms

- **Column Profile**: the observed measures of one physical column under one Operator: row count, null count,
  distinct count, and the distinct values with their frequencies.
- **profiling statement**: the read-only aggregate SELECT quvi-data writes over one physical table to collect a profile.
- **value cap**: the most values one profile keeps, 20,000.

## 3. Invariants

#### CP-I1 · A Column Profile is observation, shared and off the Version axis
- **Applies to**: every Column Profile
- **Rule**: a profile belongs to (Universe, DB Source, physical column, Operator), not to a Version. Every Version and
  every consumer in the Universe reads the same profile.
- **Why**: the customer DB is the canonical copy of what a column holds. On the Version axis a collection run on main
  could not reach branch rows, and a merge would overwrite a newer observation with an older one (CM-A9).

<!-- generated: spec-links — do not edit -->
- **Code**: `ColumnProfileStore#ensure` · `ColumnProfileTargets#profileKey`
- **Tests**: none
<!-- /generated -->

#### CP-I2 · Only required columns are profiled
- **When**: a collection pass runs
- **Evaluation**: first matching row, top to bottom, per (column, Operator)

| # | Condition | drop | collect |
|---|---|---|---|
| 1 | no rule names it on active main **or** on a live branch (writable or frozen), enabled or not, **and** a profile exists whose last collection is more than a day old | yes | no |
| 2 | no rule names it on active main **or** on a live branch (writable or frozen), enabled or not | no | no |
| 3 | no enabled rule on active main names it | no | no: only by hand (CP-C1) |
| 4 | otherwise | no | yes, when due (CP-I6) |

- **Why**: the consumer, not the profile, knows why a column is worth a query to the customer DB (ADR 0079). A rule on a
  branch or one not yet enabled still keeps its profile: collecting by hand to see the values before turning a rule on
  is how a rule is tried, and a profile that vanished a minute later would make that impossible. Only active main's
  enabled rules run on a schedule, because a branch schedule would run once per branch. A profile no rule names yet is
  kept for a day after its last collection, because a person collects while writing a rule and saves it afterwards
  (CP-C1 row 3); dropped on the next pass, it would be gone by the time the rule is saved.

<!-- generated: spec-links — do not edit -->
- **Code**: `ColumnProfileAutoCollector` · `ColumnProfileStore#drop`
- **Tests**: `ColumnProfileDropTest`
<!-- /generated -->

#### CP-I3 · A profile is collected under its Operator
- **When**: a profiling statement runs
- **If all**:
  - the profile's Operator is still valid
- **Then**: collect with that Operator's authority
- **Otherwise**: fail. Never run under another identity instead
- **Also**: the Operator is the one the requiring consumer names. No row or column permission is applied to the
  statement and it does not go through name expansion, as for a Code Mapping collection (CM-I12). The relation form
  is written in (AS-I8), read from the Version the collection was asked on; where its arguments need Request
  Attributes and no gateway fills them (AS-I4), the collection fails and says so. The Request Attributes of the
  person who asked are not used: they are not the Operator's.
- **Why**: what a profile can read is then a subset of what that person can already read, so asking for a profile
  never widens access to the customer DB.

<!-- generated: spec-links — do not edit -->
- **Code**: `ColumnProfileCollectionService#collect` · `DesignatedOperator#rejectionFor` · `PhysicalSqlGateway#unshaped`
- **Tests**: `ColumnProfileOperatorTest` · `ColumnProfileRelationFormTest`
<!-- /generated -->

#### CP-I4 · Values are kept whole up to the cap
- **Applies to**: the values of one collection
- **Evaluation**: first matching row, top to bottom

| # | Condition | cap |
|---|---|---|
| 1 | the column has more distinct non-null values than the value cap | yes: keep the most frequent, incomplete |
| 2 | a value is longer than one stored value can hold | no: leave that value out, incomplete |
| 3 | otherwise | no: keep all, complete |

- **Also**: a value is kept in the spelling the agent reads it in a result (DM-I10): a number in full digits, a date in
  its display form; text as the DB returned it.
  - on Salesforce the value cap is 1,999: an aggregate result there is one page of at most 2,000 rows and has no next
    page, so one group past the cap must fit in it. A field Salesforce cannot group by (long text area, encrypted
    text, …) has no value list; Salesforce refuses the statement and the collection records that refusal.
- **Why**: a consumer that treats the list as the whole domain (DR-I4) must be able to tell a whole list from a top
  slice. The agent copies values from results into literals, and VALUE_PENALTY holds those literals to this list, so a
  NUMBER kept as `1E+1` would push the agent off the `10` it read.

<!-- generated: spec-links — do not edit -->
- **Code**: `ColumnProfileStore#recordSuccess` · `ResultPresentation#cellText`
- **Tests**: `ColumnProfileValuesCompleteTest`
<!-- /generated -->

#### CP-I5 · Values follow Code Mapping's footing for Access Rules and Masking
- **Applies to**: reading a profile's values
- **Rule**: the values are not narrowed by Access Rules. On the operator screen they pass the viewer's Masking, as
  Code Mapping's collected values do; a viewer whose Masking cannot be determined sees them fully masked. Where a consumer
  hands them out of quvi-data for a person's agent, that person must be able to read the whole column unmasked
  (DR-C3). Values never appear in INFO logs.
- **Why**: bounded at collection by the Operator (CP-I3), they are read by operators and models, not returned to the
  asking user as rows; where they do leave for a person's client, that person's own reach bounds them. Masking on
  the screen keeps a sensitive column's values from showing to an operator who would see them masked in a result.

<!-- generated: spec-links — do not edit -->
- **Code**: `ColumnProfileQueryService#values`
- **Tests**: `ColumnProfileValuesTakeConsoleMaskingTest` · `ColumnValueReachTest`
<!-- /generated -->

#### CP-I6 · Collection runs on the requiring consumer's schedule
- **Applies to**: a required profile
- **Rule**: it has the schedule its consumer names on active main: `manual` or one cron. When several consumers
  require it, the most frequent schedule wins. Scheduled runs are claimed across instances as Code Mapping
  collections are (CM-I21), so one profile runs once per due time.
- **Why**: freshness is the consumer's need; the shared profile follows the most demanding one rather than running
  once per consumer.

<!-- generated: spec-links — do not edit -->
- **Code**: `CollectionSchedule#nextAfter` · `ColumnProfileAutoCollector` · `ColumnProfileRepository#claimAfter` · `ColumnProfileRepository#claimFirst`
- **Tests**: `ColumnProfileScheduleTest`
<!-- /generated -->

#### CP-I7 · The profiling statement is quvi-data's own, read-only and vendor-neutral
- **Applies to**: the profiling statement
- **Rule**: one SELECT over one physical table, grouping by the column and counting; no vendor-specific syntax. The
  value cap is enforced by fetching at most cap + 1 groups. In SOQL, which has neither `COUNT(*)` nor `IS NOT NULL`,
  the same statement counts `Id` and filters `!= null`, and the values statement carries its cap + 1 as `LIMIT`.
- **Why**: one build runs on every DBMS (DL-I2), and fetching one group past the cap is what tells complete from
  capped.

<!-- generated: spec-links — do not edit -->
- **Code**: `ColumnProfileCollectionService#collect` · `ProfilingStatement#of` · `ProfilingStatement#soql`
- **Tests**: `ProfilingStatementTest`
<!-- /generated -->

## 4. Contracts

#### CP-C1 · Collect now
- **When**: an operator asks to collect one profile
- **Evaluation**: first matching row, top to bottom

| # | Condition | collect |
|---|---|---|
| 1 | the person is not a Semantic Layer Maintainer | no: reject |
| 2 | a saved rule names the column | yes, under that rule's Operator |
| 3 | an active semantic column of the Version the person is editing maps the column | yes, under the person, or under the Operator of the rule being edited on that Version |
| 4 | otherwise | no: reject |

- **Why**: the same gate as a Code Mapping collection (CM-A12): collecting is observation and writes no Version row,
  so it is allowed from any Version, active main included. Row 3 is the rule being written: a person sees a column's
  values before choosing a strength and saving, so the rule need not exist yet; the column must still be one a rule
  could name (DR-C2 row 3), so collection never reaches a column no consumer could ask for. It runs under no one but
  the person or an Operator a saved rule already names, so it reads nothing a collection could not already read
  (CP-I3).

<!-- generated: spec-links — do not edit -->
- **Code**: `ColumnProfileCollectionService#collect` · `ColumnProfileCollectionService#collectDraft` · `ColumnProfileController#collect` · `ColumnProfileController#collectDraft`
- **Tests**: `DecodingRuleColumnProfileTest`
<!-- /generated -->

## 5. Intended asymmetries (false-positive guard)

#### CP-A1 · Profiles are keyed by physical column though the agent writes semantic names
- **Applies to**: a profile and the consumer that requires it
- **Rule**: both name the physical column (DR-A4); no semantic name is part of a profile's key.
- **Why**: renaming a semantic column changes no value in the DB, so it must not orphan or duplicate a profile.

<!-- generated: spec-links — do not edit -->
- **Code**: `ColumnProfileTargets#profileKey`
- **Tests**: `DecodingRuleVersionAxisTest`
<!-- /generated -->

#### CP-A2 · Separate from Code Mapping's auto codes
- **Applies to**: Column Profile values and Code Mapping auto codes
- **Rule**: they are stored apart. Only the collection machinery (Operator authority, schedule, claim, history) is
  shared.
- **Why**: an auto code is a (name, code) pair from a hand-written statement; a profile value is one column's value
  from quvi-data's statement. One store would blur both meanings and tie one feature's invalidation to the other's.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

## 6. Out of scope

- Volume, cardinality and distribution for Query Guard until a model that reads them exists.
- Histograms, min and max, correlations between columns.
- Showing values to the asking user (a consumer's concern, CP-I5).
- Code Mapping's collection queries and auto codes (`code_mapping.md`).

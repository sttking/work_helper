# Pipeline — Business Intent

> ID prefix: DP
> Related: `db_connection.md` (the target and DB source, DB-C9, DB-C10) · `data_layer.md` (DL-I14, no binary) · `sql_execution.md` (SX-C6, SX-I9) ·
>   `secret_at_rest.md` (SEC-I1) · `resources_version.md` ·
>   `notification.md` · `proxy.md` (PX-IENC5) · `display_masking.md` · `audit_log.md` (AU-I2, AU-I5) ·
>   `egress_transport.md` (ET-I1) · `list_folder.md` (LF-I2) · `service_seam.md` (SS-I8) · `ui_ux.md` (UX-C3) ·
>   `data_layer.md` (DL-I20) · `ui_ux.md` (UX-I20) ·
>   ADR fzngry · ADR n2jbga

## 1. Purpose / Why

Asking is half of what a deployment needs from its data; the other half is building it: taking data from where it
is published, keeping what came in, and putting it as tables where questions can reach it, again every night with
nobody watching. A Pipeline is that building: a definition of one source and the Streams it loads, approved by the
System Admin who saves it, run on its schedule or after another Pipeline against a DB Source quvi-data already holds, with
nothing the model writes at run time ever executed. It is the first thing quvi-data creates in an analysis-target database
and the first write that runs with no one to ask, so what makes that safe — approval of the definition, a load that
cannot leave half a table, bad records set aside instead of loaded wrong, a previous table to go back to, and a list of
everything quvi-data created — is the substance of this domain.

## 2. Vocabulary

### States

| State | Meaning |
|---|---|
| on | The Pipeline runs on its schedule or after its upstream Pipeline. |
| off | The Pipeline does not run on its schedule or after its upstream; run now, replay, backfill and reset still run it. |
| WAITING | A run is due or pressed and waits for a slot under the deployment's concurrent run cap; it has fetched nothing. |
| RUNNING | A run has started and not ended. |
| SUCCEEDED | Every Stream of the run loaded and left its target in its new shape. |
| FAILED | At least one Stream of the run failed; each failed Stream's target is as it was before the run (DP-I3). |
| SKIPPED | A schedule point or an upstream success came while another run of the same Pipeline was WAITING or RUNNING; nothing ran. |
| UNKNOWN | A WAITING or RUNNING run whose end never arrived: its instance restarted, or it outlived the stale limit. |
| BUDGET_STOPPED | A run that reached its call budget before every Stream had everything it needs and failed in none: each Stream that did not finish kept the slices it fetched and left its target as it was (DP-I28). |
| present | A Pipeline Object the latest read of its target DB Source saw. |
| missing | A Pipeline Object the latest read of its target DB Source did not see. |

### Actions

| Action | Meaning |
|---|---|
| save | Store a definition — new or changed — as the one its runs use. Saving is approving (DP-I1). |
| delete | Remove a Pipeline. Its Pipeline Objects stay listed (DP-I4). |
| run | Fetch, keep raw, transform and load each Stream once, as one run with one result. |
| run now | Run once at a person's press, whether on or off. |
| replay | Run one past run's Streams, or one of them, from its kept raw without fetching. |
| backfill | Run once at a person's press with the run variables set to a past period the person gives. |
| reset | Run once at a person's press with an incremental Stream's cursor cleared, so it fetches from the start. |
| preview | Fetch one page from the source with the definition as typed, and load and keep nothing. |
| fetch | Read the source: call the HTTP source page by page, execute the DB source's statement, or read the uploaded file or the value table in pages. |
| upload | Keep a file a System Admin gives as UTF-8 text beside a Pipeline, for its Streams to read (DP-I30). |
| keep raw | Store what one fetch returned, as text, beside its run. |
| transform | Turn fetched records into rows of a Stream's columns: apply the Stream's row filter and record steps, then read each value from its path or compute it by its column expression, and convert it to its column type. |
| filter | Leave out a record its Stream's row filter does not hold for, and count it; it is not quarantined (DP-I25). |
| round | Load a decimal with more fraction digits than its column's scale at that scale, half up, and count the record (DP-I26). |
| null out | Load null in place of a decimal too small to round, and count the record (DP-I26). |
| quarantine | Set a record aside beside its run and Stream, with its raw text and the reason, instead of loading it. |
| load | Put a Stream's transformed rows into its target table in its Sync Mode. |
| load in place | Load an adopted Stream's rows into its table itself, in its Sync Mode, with no swap (DP-I3). |
| swap | Put a fully filled new table in its target's place in one step. |
| revert | Swap a Stream's newest previous generation back into its target's place. |
| create | Make a schema or table in the target DB Source and list it as a Pipeline Object. |
| drop | Remove a Pipeline Object from the target DB Source and from the list. |
| remove | Take a missing Pipeline Object off the list; nothing in the database changes. |
| adopt | Mark a Stream as loading a table that already exists; saving the mark lists that table as a Pipeline Object of the Pipeline. |
| release | Take a table that is not missing off the Pipeline Objects list and leave it in the database as it is (DP-I4). |
| skip | Let a schedule point or an upstream success pass without running and count it. |
| wait | Hold a due or pressed run until the deployment's concurrent run cap has a slot. |
| retry | Call the same HTTP source page again within the same run. |
| carry over | Take a slice's kept raw from an earlier run into this run's raw instead of fetching the slice again (DP-I28). |
| notify | Send one Notification through Notification's gate (DP-I19). |
| refuse | Turn down a save or a press with its reason; nothing is stored or run. |

### Other terms

- **Pipeline**: one definition — a source, its Streams, a target DB Source, a schedule or an upstream Pipeline, checks
  and notifications — and its runs. It belongs to the deployment, as a DB Source does, not to a Universe.
- **Source**: where a run reads from. **HTTP source**: an HTTP API called with a source key, paged and rate-limited.
  **DB source**: read-only statements executed on another DB Source. **File source**: files a System Admin uploaded,
  each read by one Stream. **Value table source**: rows written in a Stream's definition.
- **Record format**: how bytes become records — JSON (the default), CSV or XML — and, for an HTTP response, the archive
  they come in (ZIP holding one file, or gz) and their character set (DP-I29).
- **Source key**: the credential an HTTP source sends (in a query parameter, a header, or a marked place in its address
  after the host).
- **Stream**: one kind of record the source gives — one HTTP path, one DB source statement, one uploaded file or one
  value table, called once or once per slice (DP-I21) — loaded into one target table (with its child tables, DP-I15). A Pipeline has one or more Streams of
  one source.
- **Sync Mode**: how a Stream loads into its table: **full refresh overwrite** — the table becomes exactly this run's
  rows; **full refresh append** — this run's rows are added under the run's date, replacing rows already under that
  date, and earlier dates stay; **incremental append** — records past the cursor are added; **incremental dedup** —
  records past the cursor replace the rows with the same key, and the rest stay; **history** — each key keeps one row
  per version of its values, with `valid_from` and `valid_to` (SCD Type 2).
- **Key**: the columns that identify a record of a Stream. **Cursor column**: the column whose value grows as the source
  adds or changes records. **Cursor**: the largest cursor column value a Stream has loaded (DP-I13).
- **Mapping**: a Stream's columns, each with a name, a type from the neutral type set, where its value comes from in a
  record (a path in an HTTP record, a column of the DB source's result, or a column expression) and its column handling
  (DP-I16).
- **Column expression**: a column's value written, in SQL's form, over paths of the same record instead of one path:
  paths, text, numbers and NULL; `||`; CASE; COALESCE and NULLIF; the comparisons `=` `<>` `<` `<=` `>` `>=`; IN over a
  list of values; IS [NOT] NULL; AND, OR and NOT; the hashes MD5 and SHA256; OCCURRENCE; and the functions of DP-I25 —
  text (TRIM, UPPER, LOWER, LENGTH, SUBSTRING, STRPOS, REPLACE, REGEXP_EXTRACT, REGEXP_REPLACE, NFKC), conversion (CAST,
  TRY_CAST), dates (TO_DATE, TRY_TO_DATE, TO_CHAR, EXTRACT, a date plus or minus days) and numbers (`+` `-` `*` `/`,
  unary minus, ROUND, PLAIN). A natural key is a column expression that joins the key's parts in a fixed order with a
  fixed separator; a content key is the hash of that join together with the occurrence number (DP-I25).
- **Row filter**: a Stream's condition, in a column expression's form, that a record must hold for to load (DP-I25).
- **Record step**: one step of a Stream's transform across records, listed in the definition and run in that order over
  all the records the Stream fetched in the run (DP-I31). The kinds: **latest per key** — keep, per key, the record
  that comes first in a given order; **number within key** — add a field holding a record's position among its key's
  records in a given order; **group** — replace the records by one record per key holding the key and its count, sum,
  minimum, maximum or average of an expression; **keep keys where** — keep every record of each key whose record that
  comes first in a given order holds a condition; **join** — add the fields of another Stream's matching records to each
  record, inner or left; **union** — add another Stream's records to this Stream's records.
- **Unpivot**: a child table's way to make rows from several fields of one record: each listed field becomes a row of
  its name (a constant the definition gives) and its value (DP-I27).
- **Explode**: a child table's way to make rows from one text of a record: the text split by a separator, a row per
  piece (DP-I27).
- **Blank text as null**: a Stream's choice to read every blank text value in its records as null, in every column and
  expression (DP-I25).
- **Column handling**: per column, **load**, **do not load** or **load encrypted**.
- **Overflow policy**: a decimal column's choice of what a value with more fraction digits than its scale becomes:
  **quarantine** (the default), **round**, or **round or null**, which rounds a value at or above the column's
  **overflow floor** and nulls a smaller one (DP-I26).
- **Neutral type set**: text with a length, integer, big integer, decimal with precision and scale, double, boolean,
  date, timestamp. Each is written as the target dialect's own type.
- **Target**: one DB Source and an optional schema in it; each Stream names its table.
- **Raw**: what a fetch returned, kept as text, page by page.
- **Rate window**: an HTTP source's limit of a number of calls in any span of a number of seconds, as a public API
  states its own (DP-I8).
- **Call budget**: an HTTP source's most calls one run sends, retries included (DP-I28).
- **Quarantined record**: a record a transform set aside, kept with its raw text, the column, its position and the reason.
- **Quarantine threshold**: a Stream's limit on quarantined records in one run, as a count and as a share of fetched
  records (DP-I11).
- **Generation**: the table a swap put aside; the newest is the previous generation (DP-I12).
- **Adopted Stream**: a Stream whose definition carries the adopt mark — its table already exists, built by another
  loader or a person, and the System Admin who saved the definition chose it. It loads that table in place (DP-I3)
  and keeps no generation (DP-A4).
- **Pipeline Object**: a schema or table quvi-data created in a target DB Source — a Stream's table, a child table or a kept
  generation — or the table of an adopted Stream, listed until dropped, removed or released.
- **Schedule**: a cron in KST. **Upstream**: the Pipeline whose success starts this one's run (DP-I17).
- **Operator**: the System Admin a definition names, under whose authority a run no person pressed goes out (DP-I22).
- **Freshness threshold**: how long after the last SUCCEEDED run the Pipeline's data counts as stale.
- **Trigger kind**: what started a run — schedule; dependency (which upstream run); person (who: run now or reset);
  replay (who, from which run, which Stream); backfill (who, which period).
- **Run variables**: values a definition may place in its URL, parameters, headers, body or DB source statement — the run
  date in a pattern with a day offset, the period's start and end, a key range slice's bounds, a value slice's value,
  and the Stream's cursor. A value a slice writes may place the run date and the period's start and end (DP-I21).

## 3. Invariants

#### DP-I1 · Only a saved definition runs, and only a System Admin's confirmation saves one
- **Applies to**: every run: scheduled, dependency, run now, replay, backfill and reset
- **Rule**:
  - a run executes the definition as saved — its URL, parameters, statements, Streams, mappings, Sync Modes and column
    handling — and nothing else. Run variables are filled in by quvi-data; nothing an agent or model writes at run time
    executes.
  - only a System Admin saves, on the Pipelines screen or by confirming a card (DP-C1). An agent's call saves
    nothing; it raises the card that shows the whole definition being saved.
  - any change to a definition is a save, so a changed definition runs only once a System Admin has confirmed it, and
    from then on it is the one in force. The Pipeline keeps who saved it last and when.
  - a run keeps the definition it started with; a save reaches the next run.
- **See**: DP-C1 · DP-A1
- **Why**: a Pipeline writes to a customer database with no one present, so the person who answers for each write is
  the one who approved its definition. Saving and approving are one act because a card already shows the whole
  definition to the person who confirms it; a second approval step would only repeat that showing.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: `PipelineDefinitionUnknownKeyTest`
<!-- /generated -->

#### DP-I2 · A run writes only to Pipeline Objects, under the target DB Source's own account
- **Applies to**: every create, load, load in place, swap, revert and drop on a target
- **Evaluation**: first matching row, top to bottom

| # | Condition | load | create |
|---|---|---|---|
| 1 | the target DB Source does not allow writes (DB-C10), **or** is not a direct connection | no: the run fails with that reason | no |
| 2 | the Stream's table exists, is not a Pipeline Object, and the Stream is not adopted | no: the Stream fails, naming the table | no |
| 3 | the target schema is named, does not exist, and creating it fails | no: the run fails with the database's reason | no |
| 4 | otherwise | yes | the schema and the tables when missing |

- **Also**:
  - the run uses the target DB Source's own account and nothing wider; what that account may not do, the run does not
    do.
  - every read and load on the target uses the DB Source as stored at that moment (DB-I8). Where, since the run
    started, it went inactive (DB-I6), stopped allowing writes, or was pointed at another database (its dialect,
    transport, network address, port or database name changed), the Streams not yet loaded fail with that reason; a
    changed account or password is used from the next one on.
  - an adopted Stream's table is listed by the save that carries the mark (DP-C3); a run that finds it off the list
    lists it again before writing.
- **See**: DP-I4 · DB-C10 · DP-C3 · DB-I6 · DB-I8
- **Why**: a full refresh fills a new table and swaps it in; pointed at a table someone else built, it would destroy it.
  A name that only happens to match is someone else's table, so quvi-data writes into one only when the System Admin who
  saves the definition says that table is the one to load — that saying is the adopt mark, and saving it is the
  approval (DP-I1). The account's grants bound what any write can reach, so a Pipeline needs no grant of its own.

<!-- generated: spec-links — do not edit -->
- **Code**: `PipelineLoader#load` · `PipelineLoader#loadInPlace` · `PipelineService#adopt` · `PipelineService#checkTargetTables`
- **Tests**: `PipelineAdoptedTableLoadsInPlaceTest` · `PipelineReloadInvariantTest`
<!-- /generated -->

#### DP-I3 · A load is idempotent and a failed Stream leaves its target as it was
- **Applies to**: load of each Stream that is not adopted, and load in place of each adopted Stream
- **Evaluation**: first matching row, top to bottom

| # | Condition | load | load in place |
|---|---|---|---|
| 1 | the Sync Mode is full refresh overwrite | fill a new table beside the target with this run's rows | delete every row of the table, then insert this run's rows |
| 2 | the Sync Mode is full refresh append | fill a new table beside the target with a copy of its rows, delete the copy's rows under the run's date, then insert this run's rows under it | delete the table's rows under the run's date, then insert this run's rows under it |
| 3 | the Sync Mode is incremental append | fill a new table beside the target with a copy of its rows, then insert the records past the cursor, each row carrying the run it came from; a replay of that run first deletes the rows it carries | insert the records past the cursor into the table, each row carrying the run it came from; a replay of that run first deletes the rows it carries |
| 4 | the Sync Mode is incremental dedup | fill a new table beside the target with a copy of its rows, delete the copy's rows whose key matches an incoming record, then insert the incoming records; among incoming records with one key, the one with the largest cursor value, and of equals the last fetched | delete the table's rows whose key matches an incoming record, then insert the incoming records, picked as in the load column |
| 5 | the Sync Mode is history | fill a new table beside the target with a copy of its rows; for each incoming key whose values differ from its open row, close that row (`valid_to` is this run's load time) and insert a new open row (`valid_from` is this run's load time); a key with no open row gets one; where the Stream has no cursor column and so fetches whole, an open row whose key the run did not fetch is closed | close and insert as in the load column, on the table's own rows |
| 6 | otherwise | no: the save is refused (DP-C3) | no: the save is refused (DP-C3) |

- **Also**:
  - for a Stream that is not adopted, in every Sync Mode, once every row is in and the checks pass (DP-I11, DP-I18),
    the new table is swapped into the target's place and the table it replaced is kept as the newest generation
    (DP-I12). On a failure the new table is dropped and the target is the previous table, untouched.
  - an adopted Stream loads in place in one transaction on its table: the checks (DP-I11, DP-I18) run before the
    commit, and any failure rolls the transaction back, so the table holds the rows it held. Its name, column types,
    indexes, grants, comments and the views on it stay; nothing is swapped and no generation is kept (DP-A4).
  - on a target that cannot run a write in one transaction, an adopted Stream is full refresh overwrite (DP-C3 row 3):
    a new table is created with the table's own structure (its columns, types, engine and ordering), filled and
    checked, then exchanged with the table in one step, and the content it replaced is dropped; on a failure the new
    table is dropped and the table is untouched.
  - a column a run adds to an adopted table (DP-I24) stays even when that run's load then fails.
  - in history, a key whose record was quarantined (DP-I7) was fetched: its open row stays as it is, unless another
    record of that key loads. While the key of a quarantined record cannot be read, the load closes no open row for a
    key the run did not fetch, since that record may be the key's.
  - loading the same records twice leaves the same table as loading them once, in every Sync Mode.
  - a run that starts and finds a new table left by an interrupted run drops it first.
  - each Stream loads on its own: a failed Stream leaves its target as it was, and the Streams that loaded keep their
    load. A Stream that reads its values from a Stream that did not load in the run does not fetch (DP-I23).
- **See**: DP-A2 · DP-A3 · DP-A4 · DP-I7 · DP-I12 · DP-I24
- **Why**: the account a Pipeline loads with is the one conversation writes use too, so what keeps loaded data right is
  that the next run puts it back exactly, not a database grant. A load that could fail halfway would turn one bad night
  into a broken table every question then reads. Streams of one source load into different tables, and most
  databases cannot exchange several tables in one step, so a run's Streams cannot succeed or fail as one. An adopted
  table is someone's table before it is the Pipeline's; a transaction on it keeps every load all-or-nothing without
  replacing it.

<!-- generated: spec-links — do not edit -->
- **Code**: `PipelineLoader#load` · `PipelineLoader#loadByExchange` · `PipelineLoader#loadInOneTransaction` · `PipelineRunner#runOnce`
- **Tests**: `PipelineAdoptedTableLoadsInPlaceTest` · `PipelineBackfillTwiceTest` · `PipelineCursorTest` · `PipelineFamilySwapTest` · `PipelineHistoryQuarantinedKeyTest` · `PipelineLoadNameScopeTest` · `PipelineReloadInvariantTest` · `PipelineReplayAfterRefillTest` · `PipelineRunNeedsATransactionalTargetTest` · `PipelineStreamsLoadApartTest`
<!-- /generated -->

#### DP-I4 · Everything quvi-data writes into stays listed until a person drops, removes or releases it
- **Applies to**: Pipeline Objects
- **Rule**:
  - a schema or table is listed before quvi-data creates it, and an adopted Stream's table when the definition is saved
    (DP-I2); either leaves the list only when it is dropped, removed while missing, or released.
  - each read of the target DB Source — a run's, and opening the Pipeline Objects — marks each listed object present
    or missing, with its row count and last load. A read that fails changes no mark.
  - deleting a Pipeline leaves its Pipeline Objects in the database and on the list, each still naming the Pipeline
    it came from.
  - a System Admin may drop any Pipeline Object at any time, confirming that a drop cannot be undone. A schema is
    dropped only when it holds nothing.
  - a System Admin may remove a missing Pipeline Object from the list; a present one is not removed, only dropped or
    released.
  - a System Admin may release a table that is not missing: it leaves the list and stays in the database with its rows,
    grants and everything on it. A table a saved Stream of any Pipeline loads, as its table or a child table, is not
    released; the refusal names the Pipeline and the Stream. A schema, and a table with a name a load makes (a new
    table, a generation), is not released.
  - a Stream whose table is missing loads into a new table from the start: the run creates it and clears its cursor.
    An adopted Stream's table is created the same way and then loaded in place.
  - a replay or backfill that creates an incremental Stream's missing table loads only its own records into it, so the
    Stream's next run that is not a replay or backfill fetches from the start (DP-I13). In incremental append that run
    keeps none of the table's rows; in incremental dedup it replaces the rows with the same key and keeps the rest. An
    incremental append Stream whose request carries the run date or the period, or that is sliced by period, keeps its
    rows and goes on from their largest cursor value.
- **Why**: quvi-data writing into a customer database is acceptable only if the customer can see, at any moment, exactly what
  quvi-data put there and take it away. Data people query outlives the definition that loaded it, so deleting a Pipeline
  does not silently drop tables. A table dropped outside quvi-data would otherwise stay on the list as if it held data.
  Releasing hands a table back — an adopted table whose loading moves elsewhere, a table someone else now keeps —
  without dropping data people query; releasing one a saved Stream still loads would leave quvi-data writing into a table
  it no longer lists, and a load name released would block the next load that makes it.

<!-- generated: spec-links — do not edit -->
- **Code**: `PipelineLoader#dropSchema` · `PipelineLoader#dropTable` · `PipelineObjectRegistry` · `PipelineService#releaseObject`
- **Tests**: `PipelineAdoptAndReleaseTest` · `PipelineChildTableMarkedLoadedTest` · `PipelineCursorTest` · `PipelineLoadNameScopeTest` · `PipelineReloadInvariantTest` · `PipelineTableReadErrorTest`
<!-- /generated -->

#### DP-I5 · A run starts once, never at save, never on top of another run of the same Pipeline
- **Applies to**: on Pipelines, their schedule points and their upstream successes
- **Rule**:
  - a Pipeline runs at schedule points after its definition was saved or it was turned on; a point before that does
    not run, and several missed points run once.
  - a schedule point or an upstream success that comes while a run of the same Pipeline is WAITING or RUNNING is
    skipped and counted; the count shows until a run starts again. Run now, replay, backfill and reset are refused
    while one is WAITING or RUNNING.
  - with several instances, one instance starts a run, under the shared scheduler lock.
  - a WAITING or RUNNING run whose instance restarted, or that ran past the stale limit, becomes UNKNOWN and no longer
    blocks.
- **See**: DP-C2 · DP-I17 · DP-I21
- **Why**: two runs of one Pipeline would load the same targets at once and undo each other. A skipped point hidden
  would look like a night that ran.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: `PipelineClosedRunStopsTest` · `PipelineRunStartsOnceTest` · `PipelineScheduleTest`
<!-- /generated -->

#### DP-I6 · Raw is kept as text so a run can be replayed
- **Applies to**: keep raw and replay
- **Rule**:
  - each fetch keeps what the source returned, page by page, as text beside its run: HTTP response bodies, and a DB
    source's rows as text. A response or file read from CSV, XML or an archive is kept as the JSON records it was read
    into (DP-I29), an uploaded file's and a value table's records the same. A page fetched for a value slice keeps that
    value with it, so a replay loads the value each record came from (DP-I21). A run that reached its call budget keeps
    the raw of every slice it fetched, and marks which slices were fetched through their last page (DP-I28).
  - the raw of the most recent runs is kept, as many as the deployment sets; older raw is removed with the quarantined
    records of the same runs. A run whose raw was removed cannot be replayed, and neither can a Stream whose fetch
    stopped before its last page: its raw is part of the source.
  - the quarantined records kept beside a run are bounded per Stream by the deployment (DP-I7); beyond the bound they
    are counted, not kept.
  - replay transforms and loads from the kept raw with the saved definition's Streams, mappings and Sync Modes, and
    fetches nothing. Replaying one Stream of a run is how its quarantined records are loaded again after a fix.
  - raw and quarantined records hold the source's values of columns whose handling is do not load or load encrypted,
    so they are written with the at-rest key, as Masking's encrypt writes; a save with such a column is refused where
    the deployment has no at-rest key (DP-C3). A quarantined record's reason names a load encrypted column but never
    quotes its value.
  - a response that is not text (a file, an image, an archive) fails the run, unless the definition names its format
    or archive (DP-I29).
- **See**: DL-I20 · DP-C5 · DP-I16
- **Why**: a source may change or forget yesterday's answer; keeping it lets a mapping fix be loaded again without
  calling the source. Raw grows with each run, so it lives in the long-text store and its count is bounded. A column
  kept out of the target or encrypted there was judged too sensitive to load as it is; keeping its value in plaintext
  beside the run would undo that choice in quvi-data's own database.

<!-- generated: spec-links — do not edit -->
- **Code**: `PipelineDefinitionStore#writePage` · `PipelineDefinitionStore#writeQuarantined` · `PipelineRunner#dropRaw`
- **Tests**: `DbSourceRawKeepsValueTextTest`
<!-- /generated -->

#### DP-I7 · A value that does not fit its column is never loaded in its place
- **Applies to**: transform
- **If any**:
  - a value does not convert to its column's type
  - a value is longer than its text column, or beyond its decimal's precision, or has more fraction digits than its
    decimal's scale — unless the column's overflow policy takes that last one (DP-I26)
  - a key column **or** the cursor column has no value
- **Then**: quarantine the record, naming the column, the record's position and the reason; none of its values is
  loaded
- **Otherwise**: the record's values are loaded; a field absent from a record loads as null
- **Also**:
  - a page whose record path does not exist fails the Stream; there is no record to set aside.
  - one run keeps at most the number of quarantined records per Stream the deployment sets; the records past that
    bound are counted and not kept. The count of a Stream's quarantined records is always exact, kept or not.
- **See**: DP-I11 · DP-I14 · DP-I26
- **Why**: a silently nulled or truncated value loads a table that looks right and is not. Setting the whole record
  aside keeps the table right, lets the night's other records load, and keeps what failed where a person can read it.

<!-- generated: spec-links — do not edit -->
- **Code**: `RecordTransformer`
- **Tests**: `PipelineValueFitTest`
<!-- /generated -->

#### DP-I8 · An HTTP source retries transient failures within the run, reads its answer's own result code, and keeps its rate
- **Applies to**: fetch from an HTTP source
- **Evaluation**: first matching row, top to bottom

| # | Condition | fetch |
|---|---|---|
| 1 | one call ends in a connection failure, a timeout, 429, or 5xx, **or** a 2xx answer that a retry response rule matches, before the third attempt | retry the call after a growing wait |
| 2 | a connection failure, a timeout, 429, or 5xx, or a 2xx answer that a retry response rule matches, on the third attempt | the run fails with the last response |
| 3 | any other non-2xx status | the run fails with the status and the head of the body |
| 4 | a 2xx answer that a fail response rule matches | the run fails with the code read and the rule's reason |
| 5 | a 2xx answer that an empty response rule matches on the call's first page | take no page; the call ends with no records and counts as an empty slice |
| 6 | a 2xx answer that an empty response rule matches after the call's first page | the run fails: records already taken make "no records" inconsistent |
| 7 | a 2xx answer that an end response rule matches | take no page; paging ends, and the call counts as an empty slice if it took none |
| 8 | otherwise | take the page |

- **Also**:
  - calls are spaced by at least the definition's minimum interval, retries and parallel fetches included.
  - a definition may also set a rate window: no more than its number of calls leave in any span of its seconds,
    retries and parallel fetches included. The minimum interval and the window hold together; a call that would break
    either waits.
  - a page is asked for by a page number, an offset or a cursor sent as a parameter, **or** by the page's first and last
    record positions (both included) written into marked places in the address after the host.
  - paging stops when a page returns fewer records than its size, when it returns none, or when the total the response
    gives is reached; a run that reaches the page limit fails rather than stopping short.
  - where the definition names the response's total, paging that ends on a short or empty page, or with no next cursor,
    below the last total read fails the run: a page the source cut looks the same as the last one. An end response
    rule still ends it.
  - a response rule names a path in the answer, the values it matches there, and what to do: retry, empty, end or
    fail. It may be limited to the call's first page or to the pages after it, and a fail rule carries a reason. Public
    APIs often put an error or "no data" in a 200 body, and the same code means different things on the first page
    (an error) and after it (paging is over).
  - rules are read top to bottom and the first that matches decides; a rule matches only a 2xx answer. A Stream that
    lists rules uses its own list instead of the source's. With no rules, or none that matches, a 2xx answer is a page.
  - the answer a rule reads is JSON, **or** XML whose root element is the path's first part; an answer that is neither
    matches no rule. XML is read without document type declarations or external entities.
  - a page that an empty or end rule ended is not kept: it holds no records. A Stream whose every call ended empty
    loads no rows and keeps no page, yet its fetch reached its end: a replay loads it as no records (DP-I6).
  - the code a rule read is written into the run's failure reason, never the whole answer; the count of empty slices is
    kept on the run and on each Stream's result, apart from failures.
  - every call leaves through the customer-boundary transport (ET-I1).
- **Why**: open APIs answer 503 and 429 for passing reasons, so one failed call must not cost the night's load, while a
  real error must stop at once. Many also answer errors and "no data" with 200, so status alone cannot tell "nothing
  there" from "failed" — and guessing wrong either loads a table from an error page or fails a night on an empty
  day. The person who knows the API says which codes mean what; the default stays the safe one. A run that stops
  paging early would replace a full table with part of it, so "no records" after records were taken is never silently
  an end.

<!-- generated: spec-links — do not edit -->
- **Code**: `CallPacer` · `HttpSourceFetcher#fetch` · `ResponseRules#match`
- **Tests**: `HttpSourceCallLimitsTest` · `HttpSourceResponseRulesTest` · `HttpSourceRetryTest` · `PipelineEmptySliceRunTest`
<!-- /generated -->

#### DP-I9 · A source key is kept as a DB Source password is kept
- **Applies to**: the source key of an HTTP source
- **Rule**:
  - it is stored in quvi-data's database under the DB Source password's control (SEC-I1).
  - it is typed by the person and never passes through an agent; a read shows whether it is set, never its value. A
    Resources Version records only that it changed (RV-I4).
  - instead of a typed key, a save takes the key as a sealed value (SEC-I10): the same format, version and seal key as a
    DB Source's password, with the hosts the key may be sent to beside it, `"hosts":["api.example.org", …]`. It may be a
    tool argument and a card value, on the same save that saves the Pipeline; the person types nothing and presses.
  - a sealed key is opened only when every host the saved definition sends the key to is one of its hosts: the host of
    `http.url` in the definition being saved, or of the stored one when the save leaves the definition as it is. The
    whole host is compared, whatever the letter case. Otherwise the save is refused: also when the value lists no hosts
    (a DB Source password's), when the deployment holds no seal key, when the value does not open or is not version 1,
    and when the Pipeline sends no key (a DB source, or an HTTP source that places none).
  - the opened key is stored as a typed one is, and the sealed value itself never is. The card shows that the key comes
    sealed, its slot and its hosts, never the key; a refusal says why and may name the slot and the hosts, never the key
    or the sealed value. The Audit Log line and the Resources Version stay the save's own.
  - a preview takes no sealed value: it runs with no card, so nobody would have pressed.
  - a definition never holds it: a key sent in the address marks its place there, and only the call fills it. Its place
    lies after the host, so the key never changes where it is sent; a save that marks it anywhere else is refused.
  - a run's failure reason and a preview's refusal never hold it: where a called address or the source's answer quotes
    the key, its place is masked.
  - the target's and a DB source's account and password are those of their DB Sources; a Pipeline holds none.
- **See**: SEC-C1 · SEC-I10 · DB-C9
- **Why**: the source key is the same kind of secret as a DB Source password and faces the same threats; a second
  mechanism would be a second place to guard. Many open APIs take the key in the address path, and an address is what a
  failed call quotes, so a key there is filled last and masked wherever the address is shown. A key that stands on a
  server reaches the Pipeline sealed, so no person copies it and several Pipelines need no extra approval for their
  keys. A key sealed for one service must not be sent to another address by a write that names a different url, which
  is why the hosts ride inside the seal, as the slot binds a DB Source password to its login
  (ADR [gs5acv](../adr/gs5acv-a-pipelines-source-key-comes-sealed-with-the-hosts-it-may-be-sent-to.md)).

<!-- generated: spec-links — do not edit -->
- **Code**: `PipelinesSettingArea` · `PipelinesSettingArea#sealedChange` · `PipelinesSettingArea#withKey` · `SealedPasswordOpener#openKey` · `SourceKeyDestination#hosts`
- **Tests**: `HttpSourceKeyInPathTest` · `PipelineSealedSourceKeyTest` · `PipelineSourceKeyStaysWithItsAddressTest` · `PipelinesSettingAreaTest` · `SealedSourceKeyOpenerTest`
<!-- /generated -->

#### DP-I11 · Quarantine past the threshold fails the Stream before anything changes
- **When**: a Stream's transform ends
- **If any**:
  - the Stream's quarantined records in this run exceed its quarantine threshold's count
  - they exceed its quarantine threshold's share of the records fetched for the Stream
- **Then**: the Stream fails and nothing is loaded: no swap, no commit, and its target is as it was; its quarantined
  records stay readable beside the run, up to the deployment's bound (DP-I7)
- **Otherwise**: the Stream loads (DP-I3); its quarantined records stay readable beside the run, up to the deployment's
  bound (DP-I7)
- **Also**: a threshold the definition leaves empty is zero, so any quarantined record fails the Stream.
- **See**: DP-I7 · DP-I3
- **Why**: a few bad records should not cost the night's load, but many mean the source or the mapping changed, and
  loading what is left would replace a table with a fraction of it.

<!-- generated: spec-links — do not edit -->
- **Code**: `PipelineRunner#runStream`
- **Tests**: `PipelineQuarantineThresholdTest`
<!-- /generated -->

#### DP-I12 · A swap keeps previous generations, bounded, and revert swaps one back
- **Applies to**: every Stream that is not adopted, whatever its Sync Mode: each run fills a new table and swaps it in
  (DP-I3)
- **Rule**:
  - the table a swap replaces is kept as a Pipeline Object, the newest generation of its Stream. A Stream keeps at most
    the number of generations the deployment sets; a swap that would keep more drops the oldest. Zero keeps none.
  - revert, by a System Admin, swaps the newest generation back into the target's place; the table it puts aside
    becomes the newest generation, so a second revert undoes the first. With no generation there is no revert.
  - a revert is refused while a run of the Pipeline is WAITING or RUNNING. It changes no cursor and no definition.
  - a revert swaps the Stream's child tables with its table.
  - an adopted Stream keeps no generation, and revert is refused for it (DP-A4).
- **See**: DP-I3 · DP-I4 · DP-I15 · DP-A4
- **Why**: a load that passed every check can still be wrong in a way only a person notices the next morning; putting
  the previous table back must not wait for the source or a fixed definition. An incremental or history Stream is
  wrong the same way, so every Sync Mode keeps generations, at the cost of copying its table each run. Generations are
  full tables, so their number is bounded.

<!-- generated: spec-links — do not edit -->
- **Code**: `PipelineLoader#revert` · `PipelineService#revert`
- **Tests**: `PipelineFamilySwapTest` · `PipelineRevertTest`
<!-- /generated -->

#### DP-I13 · Each incremental Stream keeps its own cursor, moved only by a committed load
- **Applies to**: the cursor of a Stream in incremental append or incremental dedup, or in history with a cursor column
- **Rule**:
  - each Stream's cursor is kept apart from the definition, in a store of its own (DL-I20).
  - a run fetches records past the cursor. The cursor moves to the largest cursor value loaded only after the Stream's
    load committed; a failed Stream leaves it where it was.
  - a run starts from the larger of the cursor and the largest cursor value already in the Stream's table, so a commit
    whose cursor move was lost is not loaded twice. After a replay or backfill created the Stream's table, runs fetch
    from the start instead, until one's load commits; an incremental append Stream that asks by date or period does not
    (DP-I4).
  - replay and backfill do not move the cursor, but one that creates the Stream's missing table clears it; reset clears
    it.
- **See**: DP-C5 · DP-I4
- **Why**: a cursor that moved past records the target never received would skip them forever, and one kept with the
  definition would make every run a change of the definition. A table a backfill created holds one period, so its
  largest value says nothing about the records before it. Fetching those again beside the rows already there would load
  them twice where no key tells them apart, so incremental append gives up backfilled rows the source no longer returns.
  A request that asks by period returns only the run's own period even from the start: filling the table anew from it
  would drop every backfilled row, so a person backfills the earlier periods.

<!-- generated: spec-links — do not edit -->
- **Code**: `PipelineCursorStore` · `PipelineRunner#startingCursor`
- **Tests**: `PipelineCursorRunVariableTest` · `PipelineCursorTest`
<!-- /generated -->

#### DP-I14 · A change in the source's shape follows the Stream's schema change policy
- **Applies to**: each run's records of a Stream, compared with its saved mapping
- **Evaluation**: first matching row, top to bottom

| # | Condition | load |
|---|---|---|
| 1 | the records carry a field the mapping does not have | yes, without it: it is added as a column whose handling is do not load until a person sets its handling, which is a save (DP-I1); the Pipeline shows the addition against the saved mapping |
| 2 | every value of a mapped field present in the run fails its column's type, **or** the DB source's result gives the column another type, and the policy is stop | no: the Stream fails, naming the field and both types |
| 3 | the same, and the policy is widen | yes: the column takes a type that holds both (a longer text, a wider number, or text) and the Pipeline shows the widening against the saved mapping |
| 4 | a mapped field is absent from every record of the run, **or** from the DB source's result, **or** a path a column expression or the row filter reads is absent from every record of the run, and the policy is stop | no: the Stream fails, naming the field |
| 5 | the same, and the policy is widen | yes: the column stays and loads null; an expression reads the path as null |
| 6 | otherwise | yes |

- **Also**: a Stream with no policy chosen stops. A value that fails while others of its field convert is a bad record
  (DP-I7), not a change of shape. A field a column expression or the row filter reads counts as mapped (row 1). A
  column expression's values are not compared with its type (rows 2, 3): a value that does not convert is a bad record.
- **See**: DP-I7 · DP-I16 · DP-I25
- **Why**: sources add and change fields without notice. A Stream that stopped at every new field would fail every
  night; one that silently dropped a vanished field would load nulls that look like data. The policy is saved with the
  definition, so the change it allows was approved. A new field may be personal data that DP-I16 would have kept
  out or encrypted, and nobody has chosen its handling, so it loads nothing until someone does.

<!-- generated: spec-links — do not edit -->
- **Code**: `SourceShape`
- **Tests**: `PipelineSchemaChangeTest`
<!-- /generated -->

#### DP-I15 · A nested array loads into a child table with its parent
- **Applies to**: a mapped field holding an array of records
- **Rule**:
  - its elements load into a child table of the Stream: one row per element, carrying its parent row's key and its
    position in the array, with columns from its own mapping. An array inside an element gets its own child table.
  - a child table is a Pipeline Object of the Stream and loads with the Stream's table, in the same swap: when a parent
    row is replaced, deleted or closed, its child rows are replaced, deleted or closed with it.
  - a Stream with a child table needs a key (DP-C3).
  - an adopted Stream has no child table (DP-C3).
- **Why**: a nested array flattened into its parent row multiplies the parent's rows or hides the elements in a text
  column; questions need them as rows that join back to their parent. A family changes together only by one swap,
  which an adopted table, loaded in place, does not take.

<!-- generated: spec-links — do not edit -->
- **Code**: `PipelineLoader#load` · `RecordTransformer#flatten`
- **Tests**: `PipelineFamilySwapTest` · `PipelineReloadInvariantTest`
<!-- /generated -->

#### DP-I16 · Each column is loaded, not loaded, or loaded encrypted by the gateway's Encryption
- **Applies to**: each column of a Stream's mapping
- **Evaluation**: first matching row, top to bottom

| # | Condition | load |
|---|---|---|
| 1 | its handling is do not load | no: the target has no such column |
| 2 | its handling is load encrypted | yes, as the value the gateway of the column's named PROXY DB Source returns for it under the column's Encryption Key Name (PX-C15), never its plaintext; quvi-data writes that value to the target over the target's direct connection |
| 3 | otherwise | yes, as converted |

- **Also**:
  - quvi-data adds no encryption of its own; the keys and the encryption are the gateway's (PX-C15). The gateway only
    encrypts: it writes nothing, and the target stays a direct connection (DP-I2, DB-C10).
  - a column expression or row filter does not read a field that a do not load or load encrypted column of the same
    table reads (DP-C3), so no expression loads what that column keeps out or encrypts.
  - a gateway that fails to encrypt a value fails the Stream; no value of that column is written in plaintext.
  - on the Pipelines screen, values of do not load and load encrypted columns in a preview, a quarantined record and raw
    are shown masked (`FULL`).
  - loaded data is read as any physical table is: the Masking of the semantic columns that point at it applies, and an
    encrypted column is read through the gateway's Decryption Key Name. A Pipeline sets no Masking of its own.
- **See**: DP-I6 · DP-C3 · PX-C15
- **Why**: a source often carries personal data the questions do not need, or need only encrypted; loading it as it is
  would put it in the customer database in plaintext. The gateway already holds the customer's keys, and a second
  encryption would be a second place to guard them. Writes stay refused on a delegated transport (DB-C10) and the
  gateway encrypts only what it is handed, so quvi-data hands it the values and keeps the write on the direct path every
  other load takes.

<!-- generated: spec-links — do not edit -->
- **Code**: `PipelineService#checkColumns` · `ProxyService#encryptValues`
- **Tests**: `PipelineChildColumnMaskedTest`
<!-- /generated -->

#### DP-I17 · A Pipeline may run after its upstream succeeds, and a dependency never forms a cycle
- **Applies to**: a definition that names an upstream Pipeline instead of a schedule
- **Rule**:
  - when a run of the upstream ends SUCCEEDED, whatever started it, the Pipeline runs once if it is on (DP-I5).
  - an upstream run that ends FAILED, UNKNOWN or SKIPPED starts nothing.
  - a save whose upstream would make a chain that returns to the Pipeline itself is refused, judged against every
    other Pipeline's saved definition.
  - a Pipeline that is the upstream of another is not deleted; the refusal names the Pipelines that depend on it.
- **See**: DP-C3 · DP-I5
- **Why**: data built on another Pipeline's table is right only after that table loaded; a fixed time guesses when that
  is. A cycle would run forever or never.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: `PipelineDependencyTest`
<!-- /generated -->

#### DP-I18 · A row-count drop caught before the swap keeps the previous table
- **When**: a Stream's new table is filled and about to swap, **or** an adopted Stream's load in place is in and about
  to commit
- **If all**:
  - the definition sets a row-count drop limit for the Stream
  - the new table, or the adopted table with this run's changes, has fewer rows than before the run by more than that
    limit
- **Then**: the Stream fails and does not swap or commit; the reason gives both counts
- **Otherwise**: swap (DP-I3)
- **Why**: a source that answers with a fraction of its data still answers 200; without the check that fraction would
  replace the table every question reads.

<!-- generated: spec-links — do not edit -->
- **Code**: `PipelineRunner#runStream`
- **Tests**: none
<!-- /generated -->

#### DP-I19 · Failure, consecutive failures and stale data notify through Notification
- **Applies to**: the events a definition chooses to notify: each FAILED run, the definition's number of FAILED runs in
  a row, and the time since the last SUCCEEDED run passing the freshness threshold
- **Rule**:
  - each chosen event notifies the recipient the definition names, in the Universe it names, through Notification's one
    gate, as the Pipeline's Operator, called from `Pipeline <name>`. The evidence is a one-row table: the Pipeline, the
    run, its state, start, end, reason and error id.
  - stale data notifies once each time the threshold is passed, and again only after a SUCCEEDED run.
  - the gate's answer is recorded in Notification's recent notifications. Nothing is retried, and notifying never
    changes a run.
- **See**: DP-I22 · DP-C3
- **Why**: a run nobody watches is found broken only when someone reads stale data; telling the person who answers for
  it is what lets a failure be fixed before morning. A second sending path would be a way around the recipient's
  conditions and caps.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### DP-I21 · Streams fetch in parallel within the deployment's caps
- **Applies to**: fetch and load across runs and within one run
- **Rule**:
  - a run fetches its Streams in parallel, except that a Stream whose values come from other Streams of the run fetches
    after all of them have ended (DP-I23). A Stream may split its fetch into slices, as the definition says: by period,
    by key range, or by a list of values, each value slice placing its values in the call. The values are written in
    the definition **or** read at each run from columns another Stream of the same Pipeline loads (DP-I23). Slices
    fetch in parallel, and the Stream loads every slice's records into its one table once every slice is in. One
    failed slice fails the Stream.
  - a Stream may declare several slices — one period, one key range and any number of value slices. It fetches once
    per combination of them (their product), every call carrying one value of each. A value slice names its variable —
    unnamed it is `${value}`, named `${value.name}` — and two slices may not fill one variable. A value slice that
    reads several columns of one Stream gives their distinct combinations — a pair is one slice, its parts are not
    multiplied with each other.
  - a column of a Stream sliced by values may carry, in each row, the value of a slice variable its record came from.
  - a value written in the definition may place the run date, or the period's start or end, in the form a call
    places them. It is filled as the run's calls are, before the first call; values that fill to the same text are
    called once.
  - a slice of written values may be marked **first with records**. Its values are then called one at a time, in the
    written order, and the fetch stops after the first value whose call returned a record — a record as the source
    gave it, before the row filter. A value called before it returned none: it is an empty slice, counted as one,
    not a failure (DP-I8). The values after it are not called. When no value returns a record the Stream loads as a
    Stream whose every slice was empty does. A call that fails fails the Stream, as any slice does. A replay loads
    the same value's records, since the kept raw holds only what was called (DP-I6). Such a slice is its Stream's
    only slice.
  - the deployment sets how many runs go at once; a run beyond it waits, in the order runs became due or were pressed.
  - the deployment sets one run's caps: how many fetches it makes at once, how many rows one Stream may fetch, and how
    many values one Stream may read from another Stream's columns, and — for a Stream with more than one slice — how
    many calls their product may make. A Stream that reaches its row cap, or whose slices would make more calls than
    the cap, fails rather than loading part; no call is made for a product beyond the cap.
  - every cap is bounded; none is unlimited. A rate window's length and calls and a call budget are caps too.
- **See**: DP-I5 · DP-I8 · DP-I23 · DP-I28
- **Why**: one night holds many Pipelines against databases other people query, so how hard quvi-data pulls is the
  deployment's to set. A Stream loaded from part of its slices would replace a full table with part of it. Many open
  APIs answer one indicator, region or table per call; without value slices each value would need a Stream and a
  table of its own, and records that do not name their value would lose it. A value that could only be written as
  text would have to be edited as the calendar moves — the report years a source keeps, or yesterday. And a source
  that publishes on some days only is asked backwards from yesterday for the latest day it has: loading every day
  asked would mix days in one table, and failing on a day without records would fail most nights.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: `PipelineCallLimitSaveChecksTest` · `PipelineFirstSliceWithRecordsTest` · `PipelineRunCapTest` · `PipelineSliceValueRunVariableTest` · `PipelineValueSliceProductTest` · `PipelineValueSlicesTest` · `RunVariablesNamedValueTest`
<!-- /generated -->

#### DP-I23 · A value slice that reads another Stream's columns reads its table
- **Applies to**: a run of a Stream whose value slices take their values from columns of another Stream of the same
  Pipeline
- **Evaluation**: first matching row, top to bottom

| # | Condition | fetch |
|---|---|---|
| 1 | the run is a replay | no: it loads from the kept raw with each page's values (DP-I6), waiting for no Stream |
| 2 | a Stream a slice reads is part of the run **and** did not load in it | no: the Stream does not fetch, says which Stream it waited for, and its target stays as it was |
| 3 | a Stream a slice reads has no table | no: the Stream fails |
| 4 | a slice's columns hold no value (a row where any of them is empty, blank text included, is no value; a row where a condition column is empty is not read) | no: the Stream fails |
| 5 | a slice's columns hold more distinct combinations than the deployment's cap (DP-I21) | no: the Stream fails |
| 6 | otherwise | yes: once per distinct combination, read when the other Stream has loaded in the run **or**, where it is not part of the run, as the table stands |

- **Reads**: a slice reads one column, or several (a pair). Beside them it may take, over the rows of each combination,
  the MIN or MAX of another column, each under a name of its own; and it may name condition columns, so only the rows
  where all of them hold a value are read — a combination none of whose rows qualifies is not called. Every column
  read is one the other Stream loads as it is. A date or timestamp reads as the text a cursor is kept as (DP-I13).
- **See**: DP-I3 · DP-I21 · DP-C3 · DP-C5
- **Why**: the other Stream's table is what that Stream means — every code it knows. Its records of one run are not:
  an incremental Stream brings only what changed, and a backfill or a reset of one Stream leaves the other out of
  the run, so only the table gives the values in every kind of run. A run that tried to refresh the list and failed
  does not fall back to the previous list, so one run never mixes two points in time. The next run corrects both. An
  empty list would make a full refresh overwrite empty its table. Each value is one call to the source, so their
  number is bounded like every cap. A pair is read together because its parts mean something only side by side — the
  table list and the cycle of that table — and a condition keeps the calls to what the other Stream's table says
  exists, since a call for nothing still spends the source's call limit.

<!-- generated: spec-links — do not edit -->
- **Code**: `PipelineRunner#partsOf` · `PipelineRunner#waves` · `TargetTableReader#values`
- **Tests**: `PipelineValuesFromColumnsTest` · `PipelineValuesFromStreamTest`
<!-- /generated -->

#### DP-I22 · A run no person pressed goes out under its Operator
- **Applies to**: runs started by a schedule or an upstream, and the notifications of every run
- **Rule**:
  - the definition names an Operator, a System Admin; left empty, it is the System Admin who saves it.
  - a scheduled or dependency run executes a DB source's statements as its Operator, and a pressed run as the person
    who pressed (SX-I9). Its loads use the target's account (DP-I2).
  - a run whose Operator no longer holds System Admin does not fetch: it fails with that reason (SX-I9 row 2).
  - the Operator is the caller of the Pipeline's notifications (DP-I19).
- **See**: SX-I9 · DP-I19
- **Why**: a run no person pressed still goes out under a person's authority. It is named in the definition, not read
  from the last save, so a one-line edit by another System Admin does not silently move every night's run to another
  identity; the card shows it like any other part of the definition.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: `PipelineOperatorTest`
<!-- /generated -->

#### DP-I24 · An adopted Stream loads into the table's own columns
- **Applies to**: each column of an adopted Stream's table or of its mapping, before a load in place
- **Evaluation**: first matching row, top to bottom

| # | Condition | load in place |
|---|---|---|
| 1 | the table has the column and the mapping does not | yes: the column is left alone; rows the run inserts get its default or null |
| 2 | the column is one the Stream's Sync Mode adds (the run's date, the run a row came from, `valid_from`, `valid_to`) and the table lacks it | yes: the run adds it first, whatever the schema change policy |
| 3 | the mapping loads the column, the table lacks it, and the policy is stop | no: the Stream fails, naming the columns |
| 4 | the same, and the policy is widen | yes: the run adds the column first, as its neutral type in the target's dialect |
| 5 | otherwise | yes |

- **Also**: the table's column types stand; a value the table refuses fails the Stream with the database's reason, and
  the load rolls back (DP-I3).
- **See**: DP-I3 · DP-I14 · DP-C3
- **Why**: the table is someone's before it is the Pipeline's, and its columns, their types and what reads them are why
  it was chosen, so the Pipeline writes into them and does not reshape them. A column the mapping needs and the table
  lacks is a change of shape like one the source makes, and the policy the person saved decides it as it does there
  (DP-I14). The columns a Sync Mode adds are what makes reloading idempotent, so a Stream cannot load without them.

<!-- generated: spec-links — do not edit -->
- **Code**: `PipelineLoader#addMissingColumns` · `PipelineService#checkTargetTables` · `TargetDialect#addColumn`
- **Tests**: `PipelineAdoptedTableLoadsInPlaceTest`
<!-- /generated -->

#### DP-I25 · A transform within one record is the definition's, evaluated by quvi-data on that record
- **Applies to**: column expressions, row filters and blank text as null, at transform
- **Rule**:
  - they are part of the definition, so saving one is approving it (DP-I1); nothing a model writes at run time is
    evaluated.
  - quvi-data evaluates them on each record, not the target database, so a value is the same on every dialect and a replay
    of a run loads the same rows (DP-I6).
  - names in an expression are paths in the record — in the array element, for a child table's column. A quoted name is
    one whole path, so `"topics.0.value"` reads the first element's `value`.
  - NULL behaves as in SQL: `||` or a comparison with a null side is null, and the row filter loads a record only when
    it holds true. When one side is a number, the other is read as a number, so the text `'10'` a source sends is
    greater than `9`; text that does not read as a number compares with a number as null. Two non-numbers compare as
    text.
  - the row filter reads the record before its columns convert. A record it leaves out is not converted, not
    quarantined and not loaded; it counts among the fetched records and as filtered in the run's record.
  - `MD5(text)` and `SHA256(text)` give the digest of the text's UTF-8 bytes as lower-case hexadecimal, and null for a
    null text. A number is read as the text a join would give.
  - `OCCURRENCE(expression, …)` gives 1, 2, 3 … to the records of one Stream's load whose listed values are all equal,
    in the order the load's stored pages hold them (page, then position in the page), so a replay gives the same
    numbers (DP-I6). Null equals null here, and a value is never confused with another by where its text ends. Every
    record the row filter lets through takes its number, including one a later column quarantines, so the numbers of
    the records after it do not move. Each call counts for itself; the same call twice in a record gives the same
    number. This is the one place an expression knows another record of the load, and it knows only that count, not
    another record's values. A column expression of the Stream itself may use it; the row filter and a child table's
    column may not, and neither may it contain another OCCURRENCE.
  - blank text as null reads blank text — empty or only spaces — as null in every column and expression of the Stream,
    its child tables included, before the row filter and the conversion.
  - PLAIN(x) is a number written without an exponent: the number a path or a text that reads as one holds, with its
    fraction digits as received and trailing zeros removed (`3.12447292479246E-7` is `0.000000312447292479246`, `1.50`
    is `1.5`, `1E+2` is `100`); a null stays null. A value that does not read as a number cannot be evaluated. The same
    value always gives the same text, so a replay loads the same rows.
  - a column expression's value converts to the column's type as a path's value does (DP-I7); a date value converts as
    its ISO text. A record on which an expression or the row filter cannot be evaluated is quarantined, naming the
    column or the row filter and never the value: a path that holds an object or an array, text that does not read as
    the number or date a function needs, a division by zero, a number out of its integer type.
  - the functions are a fixed list, the same on every dialect and every run (DP-I6); a function outside it is refused at
    save (Contracts row 20). A null argument gives null, except in COALESCE, NULLIF, CASE and OCCURRENCE. Positions
    count characters (code points) from 1.
    - text: `LENGTH(x)`; `SUBSTRING(x, start[, length])` or `SUBSTRING(x FROM start [FOR length])`; `STRPOS(x, part)`,
      the position of the first `part` or 0; `REPLACE(x, from, to)`, every occurrence; `REGEXP_EXTRACT(x, pattern[,
      group])`, the group of the first match (0 is the whole match), null when nothing matches;
      `REGEXP_REPLACE(x, pattern, replacement[, flags])`, the first match, or every match with flag `g`, and `i` for
      case-insensitive. A number or a date used as text is written as `CAST(x AS TEXT)` does.
    - the `pattern` and `replacement` of the regular-expression functions, and every date pattern, are text written in
      the expression — not a path or a computation — so that saving checks them. Regular expressions are Java's; a
      replacement refers to a group as `$1` and writes a literal `$` as `\$`; a group number the pattern lacks is refused
      at save.
    - `NFKC(x)` is the text in Unicode's compatibility form (NFKC): full-width letters, digits and signs become the
      plain ones, so `ＡＢ１` is `AB1`.
    - conversion: `CAST(x AS type)` and `TRY_CAST(x AS type)` to TEXT or VARCHAR, INTEGER, SMALLINT or BIGINT,
      DECIMAL or NUMERIC (with or without precision and scale), DATE. They differ only on a value that does not read:
      CAST quarantines the record, TRY_CAST gives null. A number reads from a number or from text that is a number as
      is (no thousands separators, units or signs of other kinds); to an integer or a scale it rounds half up; DATE
      reads ISO `yyyy-MM-dd`.
    - dates: `TO_DATE(x, pattern)` reads text by a java.time pattern, as a column's format does (the date part only,
      strict — `20230230` is not a date); `TRY_TO_DATE` gives null where `TO_DATE` quarantines. The two-digit year `yy`
      reads 00–49 as 2000–2049 and 50–99 as 1950–1999. `TO_CHAR(date, pattern)` writes a date by a pattern with date
      letters only, names in English. `EXTRACT(field FROM date)` with YEAR, QUARTER, MONTH, DAY, DOW (0 is Sunday) or
      ISODOW (1 is Monday). A pattern with `Y` (week-based year) or `D` (day of the year) is refused at save, since
      `YYYY-MM-DD` of another SQL would write another date. A date plus or minus a whole number is a date that many days
      later or earlier; a date minus a date is the days between.
    - numbers: `+` `-` `*` `/` and unary minus, exact — `/` divides to 34 significant digits, half up; text that is a
      number reads as one. `ROUND(x[, n])`, half up, to `n` decimals (0 by default, negative to tens and up).
  - arithmetic never guesses: text that is not a number in a calculation, or a date mixed with a number any other way
    than above, is not evaluable (the record is quarantined). Comparison keeps its rule: text that is not a number
    compares with a number as null.
- **See**: DP-I1 · DP-I6 · DP-I7 · DP-I11 · DP-I14 · DP-I31 · DP-C3
- **Why**: general loaders shape records on the way in — a computed column, a natural key, records left out, blank text
  made null. Without that a table another loader built cannot be loaded as it stands after it is adopted (DP-I2), and
  the difference moves into the Semantic Layer. Evaluating in quvi-data keeps a definition neutral to the target's dialect
  and a replay exact. This card holds what one record alone decides; what needs other records is DP-I31. The functions
  are what the loaders it replaces do inside a record — cut text out, read a number or a date that may not be there,
  write a date, round — so a source's tidying does not move into code. A content key — hash of the table name, every
  column's value and the occurrence number — is how a list with no natural key, whose rows may repeat, is keyed by other
  loaders; the occurrence number is the only cross-record fact it needs, so the exception stays one count and not a
  general window over the load. Numbering follows the stored pages, not the order slices happened to finish in, because
  only the stored pages are what a replay has. A filtered record is one the person chose not to load and a quarantined
  one is a failure, so filtered records are counted apart and never reach the quarantine threshold (DP-I11).

<!-- generated: spec-links — do not edit -->
- **Code**: `RecordExpression` · `RecordTransformer`
- **Tests**: `PipelineExpressionFunctionsTest` · `PipelineRecordTransformTest` · `PipelineRowFilterRunTest`
<!-- /generated -->

#### DP-I26 · A decimal with more fraction digits than its column holds follows the column's overflow policy
- **Applies to**: a value converting to a decimal column that is loaded or load encrypted, in a Stream's own columns
  and in a child table's
- **Evaluation**: first matching row, top to bottom

| # | Condition | transform |
|---|---|---|
| 1 | the value's fraction digits, trailing zeros ignored, are no more than the column's scale | convert as it is; no policy applies |
| 2 | the policy is quarantine | quarantine the record (DP-I7) |
| 3 | the policy is round | round: the value at the column's scale, half up |
| 4 | the policy is round or null, **and** the value's absolute value is at or above the column's overflow floor | round |
| 5 | otherwise | null out: the column loads null |

- **Also**:
  - integer digits beyond the column's precision are quarantined (DP-I7) under every policy, and so is a rounded value
    that no longer fits the precision (999.9996 at scale 3 carries into a digit the column lacks); a value is never
    cut off.
  - a record in which a value was rounded, and one in which a value was nulled out, are counted apart in the run's
    record, per Stream — neither is filtered nor quarantined, and neither reaches the quarantine threshold (DP-I11).
    A record counts once under each, however many of its values changed, and only when it is not quarantined.
  - the policy rounds at the scale the definition gives the column, as it quarantines at it, whether or not the table
    is adopted (DP-I24).
  - a key column or the cursor column has no policy but quarantine (DP-C3): a rounded key would merge records the
    source tells apart.
- **See**: DP-I7 · DP-I11 · DP-I24 · DP-C3
- **Why**: a source may send more digits than the table a Stream loads was built to keep — fifteen significant digits
  whatever the size of the value — and a person who chose the table's scale has already decided which digits are
  noise. Quarantine is the default because dropped digits are otherwise dropped unseen (DP-I7). Rounding what is
  large enough to keep its meaning, and nulling what rounding would turn into zero or a few digits that answer another
  question, is the person's choice, saved with the definition (DP-I1); the counts show how often the choice acted.

<!-- generated: spec-links — do not edit -->
- **Code**: `PipelineRunner#runStream` · `RecordTransformer#convert`
- **Tests**: `PipelineFanOutTest` · `PipelineNumberOverflowRunTest` · `PipelineNumberOverflowTest` · `PipelineSourceFormatTest`
<!-- /generated -->

#### DP-I27 · One record becomes several rows by its fields or by its text, in the record's own run

- **Applies to**: a child table that makes its rows by an unpivot or an explode instead of an array
- **Rule**:
  - a child table makes its rows from exactly one of an array (DP-I15), an unpivot or an explode; like an array's, its
    rows load with the Stream's table, in the same swap, each carrying its parent row's key and its place in the list.
  - an unpivot lists fields of the record, each with a name the definition gives; a row is made per listed field and
    its columns read the name as `_name`, the field's value as `_value` and its place in the list, counted from 1, as
    `_index`. A listed field the record lacks is a row of a null value.
  - an explode names a text field of the record and a separator, which is text and not a pattern; it splits the text
    into pieces, trims each and drops the blank ones, and a row is made per piece whose columns read it as `_piece` and
    its place among the split pieces, counted from 1, as `_index`. A null text makes no row.
  - the columns, column expressions and row filter of such a child table read the record itself, as the Stream's do,
    and the fields the rule above makes as well; a field the record has under one of those names is read as the made one.
  - a child table's row filter, in a column expression's form, leaves out the rows it does not hold for, and a
    child table that is distinct keeps the first of the rows whose column values are all equal within one record. A
    left-out row is not counted as filtered, and the places of the rows left stay those of the list, so a gap is not
    renumbered.
  - a row the rule cannot make (the text field holds an object or an array, or its row filter cannot be evaluated) is
    quarantined with its record, as in DP-I25; an unpivot value that does not fit its column is DP-I7's.
- **See**: DP-I7 · DP-I15 · DP-I16 · DP-I25
- **Why**: a source often sends one record that a table wants as several rows: one reading in a column per depth, one
  line with a column per period, one text of comma-joined items. Without it the only way is a Stream per column or
  per item, each calling the source again, which multiplies calls the source's quota may not allow. A row made inside
  the record's own transform keeps the call count and the replay (DP-I6) as they are, and a child table of its own
  keeps the family swapped as one (DP-I15).

<!-- generated: spec-links — do not edit -->
- **Code**: `ChildReads` · `PipelineService#checkChildShape` · `RecordTransformer#addChildRows` · `RecordTransformer#flatten`
- **Tests**: `PipelineStoredSourceRunTest` · `PipelineStoredSourceSaveChecksTest`
<!-- /generated -->

#### DP-I28 · A run stops at its call budget, and the next run carries on from the slices kept
- **Applies to**: a run of a Pipeline whose HTTP source sets a call budget
- **Evaluation**: first matching row, top to bottom

| # | Condition | fetch |
|---|---|---|
| 1 | the run is a replay | no: replay fetches nothing (DP-I6) |
| 2 | an earlier run whose raw is kept stopped this Stream at its budget and fetched a slice of the same request through its last page | no: carry over that slice's raw, calling nothing |
| 3 | the run has used its whole budget | no: stop, and fetch no more in this run |
| 4 | otherwise | yes: one call of the budget for each call sent, a retry included |

- **Also**:
  - a slice is the same request when the HTTP source, the Stream's call and the run variables put in it are the same;
    the source key is not part of it. A changed definition or a different period or value is a different slice.
  - a Stream that stopped at the budget before every slice is in loads nothing and leaves its target as it was; it is
    BUDGET_STOPPED, not FAILED, and its raw cannot be replayed (DP-C5). The run is BUDGET_STOPPED when no Stream failed;
    a Stream that failed makes it FAILED.
  - a BUDGET_STOPPED run is not a success: it starts no downstream Pipeline (DP-I17), is not a failure notice (DP-I19),
    and does not reset the time since the last SUCCEEDED run.
  - the Stream loads once, from one raw that holds every slice, when the slices carried over and the slices fetched
    together cover all of them (DP-I21); then the slices of that load are not carried over again from any earlier run.
    Slices an earlier run kept for a different request stay until their own load or until their raw is removed.
  - a run that stops again carries over what it took, so the run after it needs only the slices still missing.
  - a rate window and a call budget are bounded and at least one; a window sets both its seconds and its calls (DP-C3).
- **See**: DP-I6 · DP-I8 · DP-I21 · DP-C3 · DP-C5
- **Why**: a public API limits calls per window and per day, and past the limit it suspends the account or the key. A
  night's load larger than one day's calls cannot finish in one run, and failing it throws away what it fetched and
  asks again for the same calls. Carrying on from the kept slices spends each day's calls only on slices not yet
  fetched, and loading once all are in keeps the rule that part of a Stream never replaces the whole (DP-I21). The next
  run may carry over slices fetched a day earlier, so a source whose answer changes without its request changing
  mixes the two days; a definition that wants one point in time puts the date in the request.

<!-- generated: spec-links — do not edit -->
- **Code**: `CallBudget` · `CallBudgetReached` · `HttpSourceFetcher#sliceKey` · `PipelineRunner#carryOver` · `PipelineRunner#fetchPart`
- **Tests**: `PipelineCallBudgetResumeTest` · `PipelineEarlierRunsTest`
<!-- /generated -->

#### DP-I29 · A response or file that is not JSON is read into JSON records where it is received
- **Applies to**: an HTTP source's response whose record format or archive the definition names, and a file a System
  Admin uploaded
- **Rule**:
  - the definition names how bytes become records: a format (JSON, CSV or XML); for CSV its delimiter and whether the
    first line names the columns; a character set, and a fallback for bytes the first cannot read (such as CP949 after
    UTF-8); and, for an HTTP response, an archive — ZIP holding one file, named when it holds several, or gz.
  - quvi-data unpacks and reads the bytes where it receives them. A CSV line is one record whose values are all text, and a
    file without a header names its columns c1, c2, …. An XML document becomes a tree from its root element: a
    repeated element is an array, an attribute is `@name`, and the text of an element that also has attributes or
    children is `#text`. The path to the records starts at the root element's name (`result.list`).
  - keep raw, shape, mapping, transform and replay read that JSON and nothing else, so none of them knows the format
    and a replay needs no archive.
  - a response whose format and archive the definition does not name is JSON (DP-I6). A CSV response is not paged and
    has no records path.
  - an archive unpacks up to the deployment's limit. A ZIP with several files and none named, a named file it lacks,
    bytes that neither character set reads, and CSV or XML that cannot be read fail the run; the reason names the
    position, never a value.
  - an XML document's DTD and external entities are not read.
- **See**: DP-I6 · DP-I8 · DP-I30 · DP-C3
- **Why**: open data comes as CSV and XML, often zipped, and a loader that reads only JSON leaves out the sources that
  matter most. Turning bytes into records at the one place they enter keeps raw as text (DL-I14) and leaves the
  transform, the quarantine and the load that DP-I3 to DP-I25 describe exactly as they are. A document that may name
  a file on the server or a host inside the network would turn a source into a way to read them.

<!-- generated: spec-links — do not edit -->
- **Code**: `HttpSourceFetcher` · `PipelineService#checkResponseFormat` · `RecordDecoder`
- **Tests**: none
<!-- /generated -->

#### DP-I30 · An uploaded file and a value table are sources the saved definition carries
- **Applies to**: Pipelines whose source is a file or a value table
- **Rule**:
  - only a System Admin uploads a file, to a Pipeline that is saved. quvi-data keeps no binary (DL-I14): it unpacks the
    upload (the one file of a ZIP, a named one when there are several, or gz), reads it in the character set given
    (UTF-8, or the fallback), and keeps that UTF-8 text with the file's name, size and sha256 under a new id.
  - a kept file never changes; another upload is another id. Files stay until the Pipeline is deleted, so a past
    definition still finds its file.
  - a Stream reads one file by the id its definition names, as the format the definition says (DP-I29). Saving
    the definition is what ties the file to the Stream, so it approves which file is read (DP-I1); the save fills
    the file's name, size and sha256 from what was uploaded, and a save card shows them. A Stream whose file is not tied
    yet may be saved, and its run fails until it is.
  - a value table is written in a Stream's definition as column names and rows of text values (or null), up to a limit
    a card can show.
  - a file's and a table's records go through the same keep raw, transform and load as any source; a replay loads from
    raw and does not open the file.
  - such a Stream is not sliced.
  - each upload, refused ones included, leaves an Audit Log line (DP-C1).
- **See**: DP-I1 · DP-I6 · DP-I29 · DP-C3
- **Why**: a table people download once — a frozen publication, a code list — has no endpoint to call, and a loader
  that cannot read a file leaves it outside the data questions reach. The file is kept as text under the definition
  that names it so the person who approves the definition approves what it reads, and a failure can be replayed.
  Keeping only text is DL-I14's line; decompressing at upload is what lets a ZIP or gz be a source without keeping
  binary.

<!-- generated: spec-links — do not edit -->
- **Code**: `PipelineFileStore` · `PipelineService#checkConstants` · `PipelineService#checkFile` · `PipelineService#uploadFile` · `StoredSources`
- **Tests**: none
<!-- /generated -->

#### DP-I31 · A transform across records is the definition's, evaluated by quvi-data over a Stream's records of one run
- **Applies to**: a Stream's record steps at transform
- **Rule**:
  - the steps are part of the definition, so saving them is approving them (DP-I1); nothing a model writes at run time
    is evaluated.
  - quvi-data evaluates them over every record the Stream fetched in the run, not in the target database, so a value is the
    same on every dialect and a replay of a run loads the same rows (DP-I6). A Stream that reaches its row cap fails
    (DP-I21), so a step never reads part of a Stream. For an incremental Stream the records are those past the cursor.
  - a run does the row filter first (DP-I25), then the steps in the order the definition lists them, then the columns:
    their paths and column expressions read the records the last step left, and the values convert (DP-I7). Every field
    a step adds is named in the definition and is read as a path.
  - an order is a list of column expressions, each ascending or descending, a null last whichever way it goes. The
    record a step takes from a key's records is the one that comes first in the order, so the newest is the first of a
    descending order. Two records equal under the order keep the order the kept raw lists them in, so the one a step
    keeps is the same on a replay. Values of different kinds order numbers (a text that reads as one included), then
    dates, then true and false, then text.
  - keys, join conditions and conditions are in a column expression's form and compare as it does (DP-I25): a null
    never equals a null, so a record whose join condition is null matches nothing; records with a null key are one
    group and one key, as in SQL. A key holds a number as a number and a text as it is written, so `1` and `"1"` are
    two keys, and `"01"` and `"1"` too.
  - a group lists the fields it keeps, each a name and an expression, and its aggregates, each a name, a function and an
    expression: COUNT of no expression counts the key's records, every other aggregate is over the values that are not
    null and is null where there is none; a value SUM or AVG cannot read as a number quarantines its record.
  - a join's condition is any such condition over the record and the other Stream's record, which it reads as `this.`
    and `other.` paths, so it may be a key's equality or a range; the fields a join adds are named in the definition,
    each an expression over the same two. A record with several matches becomes several records; an inner join leaves out a record with
    none, a left join keeps it with the added fields null.
  - a join and a union read another Stream of the same Pipeline, as that Stream's own steps left its records (DP-I32).
    That Stream is fetched, not loaded, before this one transforms, and may itself load or not. Streams that read each
    other's records never close a cycle (DP-C3).
  - a record a step leaves out (latest per key, keep keys where, an inner join) is counted as filtered like one the row
    filter leaves out, not quarantined. A record on which a step cannot be evaluated is quarantined, naming the step;
    where keep keys where cannot judge the record that comes first of a key, that record is quarantined and the key's
    other records are left out.
  - a child table's rows come from the records the steps left (DP-I15).
- **See**: DP-I1 · DP-I6 · DP-I15 · DP-I21 · DP-I25 · DP-I32 · DP-C3
- **Why**: general loaders keep the newest record of a key, add up a group, number rows, join two lists and unite
  them on the way in, and a table another loader built cannot be taken over (DP-I2) while that stays with the loader.
  The steps are listed in the definition and run by quvi-data on the records of one run, so a person approves exactly what
  runs, no dialect changes a value, and the kept raw is enough to load the same rows again. A step has to see a whole
  Stream to be right, which is why a Stream that could not be fetched whole fails instead of loading part.

<!-- generated: spec-links — do not edit -->
- **Code**: `PipelineRunner#runSteps` · `RecordStepChecks` · `RecordSteps` · `RecordTransformer#stepRecords` · `StreamRecords`
- **Tests**: `PipelineRecordStepSaveChecksTest` · `PipelineRecordStepsRunTest` · `RecordStepsTest`
<!-- /generated -->

#### DP-I32 · What a join or union reads of another Stream
- **Applies to**: a Stream whose record steps include a join or a union, at transform
- **Evaluation**: first matching row, top to bottom

| # | Condition | transform |
|---|---|---|
| 1 | the run is a replay **and** the run kept no table rows of the other Stream **and** its raw of that run was removed, **or** its fetch stopped before its last page | refuse the replay (DP-I6) |
| 2 | the run is a replay | reads what that run read: the table rows it kept of the other Stream (rows 4 and 5), else the other Stream's kept raw |
| 3 | the other Stream is part of the run **and** its fetch failed | does not run: this Stream does not load, says which Stream it waited for, and its target stays as it was |
| 4 | the other Stream is not part of the run | reads the other Stream's table as it stands, and keeps the rows it read with this Stream's raw of the run |
| 5 | the other Stream is part of the run **and** is incremental (append or dedup) | reads its table as it stands once it has loaded in the run (where it did not load, this Stream does not load, as in row 3), since its records of the run are only what changed; keeps the rows it read as in row 4 |
| 6 | otherwise | reads the records the other Stream fetched in this run |

- **Reads**: a table read as it stands (rows 4 and 5) gives records whose fields are the other Stream's columns that
  it loads as they are, by the column's name, whatever the paths those columns read; a record read from raw (rows 2
  and 6) has the fields the source gave and the steps added. A join or union on a Stream that may be read either way
  names the fields both have.
- **See**: DP-I6 · DP-I23 · DP-I31
- **Why**: a join of two Streams that mixed two points in time would load rows no source ever held, so a Stream that
  is part of the run is read from this run whenever its records are whole. A Stream left out of the run, or one whose
  records of the run are only what changed, has its table as the whole of what it means, as a value slice reads it
  (DP-I23). A replay has no other source than what the run read, so it reads that — the kept raw, or the table rows
  kept beside this Stream's raw — or is refused, as a replay of a value slice does (DP-I23 row 1).

<!-- generated: spec-links — do not edit -->
- **Code**: `PipelineRunner#recordsMissed` · `PipelineRunner#tableRows` · `StreamRecords` · `TargetTableReader#rows`
- **Tests**: `PipelineRecordStepReadsRunTest`
<!-- /generated -->

## 4. Contracts

#### DP-C1 · Who works on Pipelines, and through which door
- **Applies to**: save, delete, turn on or off, run now, replay, backfill, reset, preview, upload, revert, drop, remove,
  release, folders, and reading Pipelines
- **Rule**:
  - only a System Admin does them and reads them, as for DB Sources (DB-C9).
  - upload is on the Pipelines screen only: a file's bytes never pass through an agent. The agent may tie an uploaded file
    to a Stream by saving a definition that names its id.
  - they are on the operator tools as a tool pair of their own (UX-C3): `ReadPipelines` gives the Pipelines, each one's
    definition, its runs and the Pipeline Objects; each operation of `EditPipelines` is a confirmation card a System
    Admin confirms, and a save there approves as on the screen. The Pipelines screen in the Resources bundle is the
    other door, on the same core path (UX-I20). This spec promises no operator-tool operation beyond those the pair has.
  - a save card shows the whole definition being saved and, for a change, each changed part's current and new value.
    A source key that comes sealed is a line of the card: its slot and its hosts, never the key (DP-I9).
  - Pipelines have folders as a deployment list (LF-I2).
  - raw, quarantined and previewed records are not offered to agents; they are customer data the run does not need to
    show. The agent reads where a run quarantined records (Stream, page, record number, column, reason) and the fields a
    preview found, never the records. The person who presses preview on the Pipelines screen gets its sample through a
    screen tool (MSF-SC23).
  - each save, turn on or off and delete is a Resources Version of the Pipeline (RV-I1). Reverting to a past
    definition saves it again (DP-I1).
  - each of these operations, refused ones included, and each create, adopt, swap, load in place, revert and drop on a
    target leaves an Audit Log line (AU-I2); a scheduled or dependency run's lines name the Pipeline as Actor (AU-I5).
- **See**: DP-I1 · DP-I9 · UX-C3 · MSF-SC23
- **Why**: a Pipeline writes into a DB Source, which is shared by every Universe; the person who may change a DB Source
  is the one who may decide what is written into it.

<!-- generated: spec-links — do not edit -->
- **Code**: `PipelineController` · `PipelineObjectsView` · `PipelineRunViews` · `PipelinesSettingArea`
- **Tests**: `PipelineAdoptedTableAuditLineTest` · `PipelineDroppedGenerationAuditLineTest` · `PipelineOperationsCardTest` · `PipelineSaveCardSavesWhatItShowedTest` · `PipelineSaveOverAChangedDefinitionTest`
<!-- /generated -->

#### DP-C2 · What an operator sees of each Pipeline
- **Applies to**: the Pipelines list, one Pipeline's read, its runs, its quarantined records and its Pipeline Objects
- **Rule**:
  - the list: each Pipeline's name, its folder, its target DB Source and one state — last run SUCCEEDED, FAILED,
    WAITING or RUNNING, or off.
  - one Pipeline: the last run's state, start, end and trigger kind;
    the next schedule point in KST, or that it runs after its upstream succeeds, or none when off; time since the last
    SUCCEEDED run against the freshness threshold; the notification recipient and events; the count of skipped points
    and upstream successes; who saved the definition last, and when.
  - its definition: the source, its Streams (each one's table, whether it is adopted, Sync Mode, key and cursor column,
    column count, and the count of do not load and load encrypted columns), each Stream's mapping with its column
    expressions, row filter and blank text as null, the schedule or upstream, the checks and thresholds.
  - its runs, newest first, filtered by state and by period and paged: each run's start, duration, state, trigger kind,
    and rows fetched, loaded, quarantined, filtered, rounded and nulled out. Opening a run shows each Stream's result, and for a failure its
    reason and error id (SS-I8).
  - its quarantined records, per run and Stream: the reason, the column, the position and the raw record.
  - its Pipeline Objects: DB Source, name, present or missing, row count, last load, and the generations a revert can
    swap back.
- **Why**: a run nobody watches is checked afterwards; these are what tell an operator whether last night loaded, what
  broke, what was set aside, and when it tries next.

<!-- generated: spec-links — do not edit -->
- **Code**: `PipelineService#get` · `PipelineService#objects` · `PipelineService#quarantined` · `PipelineService#runs`
- **Tests**: `PipelinesSettingAreaCarriesWhatTheScreenShowsTest`
<!-- /generated -->

#### DP-C3 · What a save checks
- **When**: a definition is saved
- **Evaluation**: first matching row, top to bottom

| # | Condition | save |
|---|---|---|
| 1 | the target DB Source does not allow writes (DB-C10) | refuse, saying a System Admin turns writes on |
| 2 | the target's dialect has no writing of the neutral type set | refuse, naming the dialect |
| 3 | a Stream's Sync Mode is not full refresh overwrite, and the target cannot run a write in one transaction | refuse: only full refresh overwrite loads there |
| 4 | a Stream in incremental dedup **or** history, **or** with a child table, names no key; **or** an incremental Stream names no cursor column | refuse, naming the Stream |
| 5 | a DB source's statement is not read-only (SX-C3) | refuse |
| 6 | a name (schema, table, column) is not letters, digits and underscores starting with a letter, **or** is too long for the target | refuse, naming it |
| 7 | the schedule is not a valid cron, **or** the definition names both a schedule and an upstream | refuse |
| 8 | two Streams or child tables name one table, **or** a table another Pipeline loads | refuse, naming the table |
| 9 | a column is load encrypted and names no Encryption Key Name, **or** names no gateway, **or** its gateway is not a PROXY DB Source (DP-I16); **or** a key or cursor column is not loaded as converted | refuse, naming the column |
| 10 | a Stream has a do not load or load encrypted column and the deployment has no at-rest key (DP-I6) | refuse, saying the at-rest key is injected first |
| 11 | the upstream does not exist, **or** would close a cycle (DP-I17) | refuse, naming the chain |
| 12 | a notification is chosen and the named recipient is not one of the named Universe's, **or** the Operator does not stand in that Universe | refuse |
| 13 | the Operator does not hold System Admin | refuse |
| 14 | a Stream sliced by values has a slice that neither writes values nor reads them from columns, has a blank value **or** a repeated value, or two slices fill one variable (the unnamed `${value}` included); **or** its call places no value variable of a slice **or** places one no slice fills; **or** it has two period slices or two key range slices; **or** a Stream not sliced by values places a value slice's variable in its call **or** has a column carrying it; **or** a column carries a variable no slice of its Stream fills; **or** a written value places a run variable other than the run date and the period's start and end, **or** a date in a pattern that cannot be read; **or** a slice marked first with records does not write its values, **or** is not its Stream's only slice (DP-I21) | refuse, naming the Stream |
| 15 | a value slice both writes values **and** reads them from columns, or names both one column and several; **or** reads them from a Stream the Pipeline does not have, from its own table, **or** from a column that Stream does not load as it is into its own table (a child table's column, do not load **or** load encrypted), an aggregate or condition column included; **or** an aggregate is not MIN or MAX **or** its name collides with another variable; **or** Streams that read each other's columns, through any of their slices, close a cycle (DP-I23) | refuse, naming the Stream or the cycle |
| 16 | an adopted Stream has a child table (DP-I15) | refuse, naming the Stream |
| 17 | a Stream adopted in the saved definition is saved without the mark, **or** its table is named, as a Stream's own **or** a child table, by a Stream that is not adopted (DP-A4) | refuse, naming the table and saying how to let it go: take the Stream out and release the table, or load a new table name |
| 18 | the target can be read, **and** a Stream that is not adopted names a table, its own **or** a child table, that exists and is not a Pipeline Object (DP-I2) | refuse, naming the table and saying the adopt mark is how to load it |
| 19 | the target can be read, **and** an adopted Stream's table exists, its policy is stop, and columns its mapping loads are missing from the table (DP-I24) | refuse, naming the columns |
| 20 | a column expression **or** row filter is not in a column expression's form, **or** a column names both a path and a column expression, **or** an expression **or** row filter reads a field a do not load **or** load encrypted column of the same table reads (DP-I16, DP-I25) | refuse, naming the Stream and the column or the row filter |
| 21 | a column that is not a decimal names an overflow policy other than quarantine; **or** a decimal column's policy is round or null and it names no overflow floor above zero, **or** names a floor under another policy; **or** a key or cursor column names a policy other than quarantine (DP-I26) | refuse, naming the Stream and the column |
| 22 | a child table makes its rows from none or more than one of an array, an unpivot and an explode, **or** an unpivot lists no field or one name twice, **or** an explode names no path or no separator, **or** a child table's row filter is not in a column expression's form, **or** a column of a child table that unpivots or explodes reads, or loads as it is, a field a do not load **or** load encrypted column of the same record reads (DP-I16, DP-I27) | refuse, naming the Stream and the child table |
| 23 | a response rule (the source's, **or** a Stream's own) names no path, no value **or** a blank one, no action; **or** is an empty rule limited to the pages after the first; **or** has a reason beyond its length limit **or** one holding a marked place; **or** a list holds more lines than the limit (DP-I8) | refuse, naming the rule's line |
| 24 | an HTTP source sets only one of a rate window's seconds and calls, **or** a rate window's seconds or calls or a call budget is below one **or** beyond its bound (DP-I21, DP-I28) | refuse, naming the field |
| 25 | an HTTP response format the run could not read — CSV with paging or a records path, a character set the JVM does not know, an archive file name on anything but ZIP — **or** a file source's Stream names a file the Pipeline does not hold, names XML without a records path, or names CSV with one, or states an archive or character set (those are set at upload), **or** a file source is saved on a Pipeline not yet saved (DP-I29, DP-I30) | refuse, naming the Stream |
| 26 | a value table has no column, a blank, repeated or dotted column name, no row, more rows than the limit, or a row of another width; **or** a Stream of a file or value table source is sliced or carries another source's fields (DP-I30) | refuse, naming the Stream |
| 27 | a record step or an order is not in the form DP-I31 gives, **or** names a field the Stream's records cannot have, **or** a join or union reads a Stream the Pipeline does not have **or** its own, **or** Streams that read each other's records close a cycle, **or** a step adds a field twice, **or** reads one a group left out, **or** a step reads a field a do not load **or** load encrypted column of the same table reads, or one the Stream it joins does (DP-I16, DP-I31) | refuse, naming the Stream and the step |
| 28 | otherwise | save: the definition is in force from the next run (DP-I1); each adopted Stream's table is listed as a Pipeline Object of the Pipeline (DP-I2) |

- **Also**: a save whose read of the target fails is not refused by rows 18 and 19; the run checks the same again
  (DP-I2, DP-I24). A save fills a file's name, size and sha256 from the upload, whatever the request says.
  Too long for the target (row 6) is longer than that engine's own limit for a name, where the product knows it,
  and the shortest limit among the engines where it does not; a table's name also leaves room for what a load adds
  to it.
- **Why**: what a run will refuse is refused when the person can still fix it, not at night. Reading the target only
  moves that refusal earlier; the run's own check is the guard, so a target that cannot be read at save does not block
  saving.
  An adopted table loaded without the mark would be swapped by the next run: the table set aside as a generation and
  then pruned, the new one without its column types, indexes, grants and views — the overwrite nobody chose that DP-I2
  exists to prevent, from one unticked box.

<!-- generated: spec-links — do not edit -->
- **Code**: `PipelineService#check` · `PipelineService#checkChildShape` · `PipelineService#checkExpressions` · `PipelineService#checkOverflow` · `PipelineService#checkResponseRules` · `PipelineService#checkStillAdopted` · `PipelineService#checkStream` · `PipelineService#checkTargetTables`
- **Tests**: `PipelineAdoptAndReleaseTest` · `PipelineAdoptSaveChecksTest` · `PipelineExpressionSaveChecksTest` · `PipelineFanOutSaveChecksTest` · `PipelineLoadNameRefusedTest` · `PipelineNameLengthFollowsTheTargetEngineTest` · `PipelineOverflowSaveChecksTest` · `PipelineRecordStepSaveChecksTest` · `PipelineResponseRuleSaveChecksTest` · `PipelineSaveChecksOtherPipelinesInsideTheFenceTest` · `PipelineSliceValueSaveChecksTest` · `PipelineStoredSourceSaveChecksTest` · `PipelineValueSlicesRefusedTest` · `PipelineValuesFromRefusedTest`
<!-- /generated -->

#### DP-C4 · A preview reads one page and loads nothing
- **When**: a System Admin presses preview
- **Rule**:
  - preview fetches one page of one Stream with the definition as typed, saved or not, and the source
    key as typed or as stored. It loads, keeps and records nothing but the Audit Log line.
  - it shows a sample of the records and the schema it discovered: each field's path and the neutral type its values
    fit, and the arrays that would become child tables.
  - a DB source's preview runs its statement only if read-only (SX-C3), and returns at most one page of rows.
  - a file source's preview reads the first page of the Stream's uploaded file, and a value table's preview its
    first rows, on a saved Pipeline for the file.
- **Why**: writing a mapping blind costs a night of failed runs per guess; one page shows what the source really
  sends. It writes nothing, so it needs no save.

<!-- generated: spec-links — do not edit -->
- **Code**: `McpPipelinePreviewTool` · `PipelinePreview` · `PipelineService#preview`
- **Tests**: `McpPipelinePreviewToolTest`
<!-- /generated -->

#### DP-C5 · What replay, backfill and reset run
- **Applies to**: replay, backfill and reset, each pressed by a System Admin
- **Evaluation**: first matching row, top to bottom

| # | Condition | run |
|---|---|---|
| 1 | the run would replay or backfill a history Stream | no: refused for that Stream, which only moves forward |
| 2 | the run would backfill a full refresh overwrite Stream | no: refused for that Stream, which would replace today's table with a past period |
| 3 | the run would reset a Stream that is not incremental append **or** incremental dedup | no: refused for that Stream |
| 4 | a replay whose run's raw was removed, **or** whose chosen Stream's fetch stopped before its last page | no: refused (DP-I6) |
| 5 | the run would replay an incremental append Stream whose table holds, from a later run that is not a backfill, a record whose cursor value is not past the largest in the replayed raw | no: refused for that Stream, whose table would hold the same records twice (DP-I3) |
| 6 | the run would backfill an incremental append Stream, or replay a backfill of one, and the cursor values of the records to load, smallest to largest, overlap those of the rows another run loaded into its table; **or** would replay any other run of one, and they overlap those of the rows a backfill loaded | no: refused for that Stream, whose table would hold the same records twice (DP-I3) |
| 7 | otherwise | yes |

- **Also**:
  - a backfill sets the period's start and end to the past period given, and the run date to its end.
  - in row 6 another run is any run but the one whose rows the load replaces: the replayed run, or the first backfill
    of the same period (DP-I3 row 3). The Stream fails as in row 5, with the other run named and its table as it was. A
    period that reaches into records already loaded is not backfilled; a person backfills the periods the table lacks,
    or resets.
  - a reset fills the Stream's table anew from the source's start and swaps it in (DP-I3 row 1), or for an adopted
    Stream deletes the table's rows and inserts in the same transaction; its cursor then becomes the largest value
    loaded.
  - none of them moves a cursor except reset (DP-I13).
  - row 5 is decided by the rows in the table when the Stream loads, so the refused Stream fails with the later run
    named, its table stays as it was, and the other Streams of the replay load. After a reset, or after a run that
    filled a missing table again, an older run is refused; the later run can still be replayed.
- **Why**: a past period loaded over a whole-table Sync Mode would replace current data with old, and a history only
  records changes in the order they were seen. An incremental append Stream has no key, so what tells that a later run
  already loaded a record is the cursor: a run that went on from an earlier one loads only records past it. A backfill
  loads a past period wherever the cursor stands, so it is told apart by where its cursor values lie: a run loads every
  record of its fetch, so a record whose cursor value falls among a run's rows is one that run fetched too. Replacing
  the other run's rows instead would delete rows the source may no longer return.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: `PipelineBackfillTwiceTest` · `PipelinePressRestrictionsTest` · `PipelineReplayAfterRefillTest`
<!-- /generated -->

## 5. Intended asymmetries

#### DP-A1 · A Pipeline writes with no one to ask
- **Applies to**: runs no person pressed, set against SX-C6 row 5
- **Rule**: SX-C6 refuses a write where no person can be asked; a Pipeline's run writes with no person present. The
  approval is the definition's, given once by the System Admin who saves it, not each statement's.
- **Why**: a write that waits for a person every night is not a schedule. What SX-C6 guards against — a statement no
  person saw — does not exist here: every statement a run issues follows from a definition a person approved (DP-I1).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### DP-A2 · Under a swap, a table may be briefly absent
- **Applies to**: swap and revert on a dialect that cannot exchange two tables in one statement
- **Rule**: the old table is renamed aside, the new one renamed into place; between the two renames a query may find no
  table. Where the dialect exchanges or renames both in one statement, there is no gap.
- **Why**: putting a whole new table in place atomically is not something every engine offers; a moment's absence is
  better than a half-filled table, and a failure in between renames the old table back (DP-I3 row 1).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### DP-A3 · Loaded data is not protected from conversation writes
- **Applies to**: a target table a person changes through a conversation's write
- **Rule**: the change stands until the next run: a full refresh overwrite then puts the table back, a full refresh
  append the rows under its date, an incremental dedup the rows it carries; incremental append and history keep it. A
  Pipeline Object carries no grant that keeps other writes out.
- **Why**: the target's account is the one conversation writes use, and quvi-data does not hold a second account for it.
  What guards loaded data is approval of the writes on both sides and the next run's exact reload (DP-I3).

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### DP-A4 · An adopted Stream keeps no generation and has no revert
- **Applies to**: adopted Streams, set against DP-I12
- **Rule**: an adopted Stream loads its table in place (DP-I3) and keeps no generation; revert is refused for it. A
  failed load still leaves the table as it was (DP-I3); a load that passed every check and is wrong is put right by a
  fixed definition, a replay or a backfill, not by revert. A saved adopted Stream keeps the mark: a save that takes it off,
  or has another Stream load that table without it, is refused (DP-C3).
- **Why**: general pipeline loaders load an existing table in place. Swapping a filled copy in would move the table's
  grants, comments and the views on it onto the copy or leave them on the table set aside, and the table's identity is
  why the person chose it; keeping a full copy per run beside a table quvi-data did not size would double it.

<!-- generated: spec-links — do not edit -->
- **Code**: `PipelineRunner#runStream` · `PipelineService#revert`
- **Tests**: `PipelineAdoptAndReleaseTest` · `PipelineAdoptedTableLoadsInPlaceTest`
<!-- /generated -->

## 6. Out of scope

- Response formats other than JSON, CSV and XML, archives other than ZIP and gz, and binary sources: bytes are read as
  text (DL-I14), and a file is unpacked when it is uploaded.
- Files fetched from an address or a share (SFTP, object storage): a file is uploaded by a person.
- Transformation across records beyond a Stream's record steps: lookups across Pipelines (a value slice reads only a
  Stream of its own Pipeline, DP-I23; a join or union reads only one, DP-I31; Pipelines are joined by upstream,
  DP-I17), and derived tables built by SQL a person writes. A transform within one record — a column expression, a row
  filter, blank text as null, and rows made from one record's fields or text — and the record steps are in scope
  (DP-I25, DP-I27, DP-I31).
- Functions beyond the list in DP-I25 — times of day, time zones, locale-dependent names, aggregates and window
  functions; an expression that reads another column's computed value instead of the record's paths.
- Log-based change data capture: each DBMS keeps its log its own way, which a database-neutral product cannot follow;
  incremental loads read a cursor column instead.
- Streaming: a Pipeline runs as batches.
- One Stream loading several tables beyond its child tables — a Stream fetched in several slices still loads one table
  (DP-I21); one source loaded to several targets is several Pipelines.
- Operator-tool operations on Pipelines beyond the setting area as it stands (UX-C3).
- Moving an existing loader's operation (timers, key delivery, its accounts) onto a Pipeline; its tables are adopted
  (DP-I2), the rest stays with it.
- Grants on the target: what its account may do is the customer's.

## Appendix

### Open questions

- None.

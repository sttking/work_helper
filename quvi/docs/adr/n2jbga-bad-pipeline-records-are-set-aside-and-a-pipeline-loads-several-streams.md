# n2jbga. Bad Pipeline records are set aside, and a Pipeline loads several Streams — Decision Record

> Date: 2026-12-12
> Decision: records that fail type, required-column or key checks are quarantined instead of failing the run, up to a
>   threshold. Every swap keeps bounded previous generations for revert. A Pipeline loads several Streams of one source,
>   each in one of five Sync Modes, and may run after an upstream Pipeline. Shared modules are reused: Notification, the
>   gateway's Encryption, Masking, Audit Log, Resources Version, the scheduler lock, egress transport. Saving stays
>   approving (fzngry).
> Rejected: failing the whole run on one bad value — one malformed record would cost the night's load of every other
>   record; a new encryption mechanism for loaded columns — the gateway already holds the customer's keys; SQL-derived
>   tables, log-based CDC and streaming — see §2.
> Relation: partially supersedes [fzngry](fzngry-an-approved-pipeline-creates-tables-and-writes-with-no-one-to-ask.md)
>   §2 (the load modes: one table in replace, merge or snapshot). Issue #10094.
> 영향 도메인: `pipeline.md` (DP-I3, DP-I7, DP-I11–DP-I22, DP-C2–DP-C5) · `notification.md` · `list_folder.md` (LF-I2) ·
>   `egress_transport.md` (ET-I1) · `proxy.md` (PX-C15) · `ui_glossary.md`

## 1. Context

fzngry shipped Pipeline narrow: a value that did not fit failed the run, one Pipeline loaded one table in one of three
load modes, and runs started only on a schedule. The design discussion that followed (#10084) set the bar at what
common ingestion and scheduling tools offer, and the operations screen (#10094) needs quarantined rows, revert,
Streams, dependency and notifications to draw at all.

## 2. Decision

- **Quarantine.** A record whose value fails its type, a required column or a key check is set aside with its raw text
  and reason, and the run goes on. Past the Stream's threshold, the Stream fails and nothing swaps or commits.
- **Revert.** A swap keeps the table it replaced as a generation, up to a deployment-set number; revert swaps it back.
- **Streams and Sync Modes.** One Pipeline, one source, several Streams, each into one table (and child tables for
  nested arrays): full refresh overwrite, full refresh append, incremental append, incremental dedup, history (SCD
  Type 2). Each incremental Stream keeps its own cursor. A schema change policy decides new, changed and vanished fields.
- **Dependency and notification.** A Pipeline may run after its upstream succeeds instead of on a schedule; a cycle
  refuses the save. Failure, consecutive failures and stale data notify through Notification, as the Pipeline's Operator.
- **Column handling.** Each column is loaded, not loaded, or loaded encrypted by the gateway's Encryption.
- **Approval stays a save.** A System Admin's save, on the screen or by confirming QuviBot's card, is the approval and
  puts the definition in force at once (fzngry, DP-I1).
- **Not done.** SQL-derived tables: quvi reads the sources in place to answer, which stands in for a derived layer.
  Log-based CDC: each DBMS keeps its log its own way, against a database-neutral product; incremental loads read a
  cursor column. Streaming.

## 3. Why

The person's decision (#10094, settling #10084) was to give Pipeline what common ingestion and scheduling tools have,
reusing quvi's shared modules rather than building new ones. Failing the run on one value protected the table but cost
every other record; quarantine keeps the table right and the bad records readable, and the threshold keeps a broken
source from loading a fraction of a table. A kept generation turns a bad night into one revert instead of a reload from
a source that may have forgotten yesterday. Approval was not reopened: the person's decision of 2026-12-13 kept saving
as approving, as fzngry had it.

## 4. Consequences

- **`pipeline.md`** — DP-I7 (a value that does not fit is quarantined), DP-I11 (threshold), DP-I12 (generations and
  revert), DP-I3 (load per Sync Mode), DP-I13–DP-I22, DP-C4, DP-C5; the load mode vocabulary gives way to Sync Mode.
- **`notification.md`** — Pipeline is a caller of the one gate.
- **`list_folder.md`** — LF-I2 lists Pipelines.
- **`egress_transport.md`** — ET-I1 covers a Pipeline's HTTP source.
- **`proxy.md`** — PX-C15: the gateway's `/encrypt` encrypts the values of a load encrypted column.
- **`ui_glossary.md`** — `Pipeline` and `Notification` rewritten; `Stream` and `Sync Mode` added.

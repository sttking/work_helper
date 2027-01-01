# fzngry. An approved Pipeline creates tables in the target DB Source and writes with no one to ask — Decision Record

⚠️ **Partially superseded by ADR [n2jbga](n2jbga-bad-pipeline-records-are-set-aside-and-a-pipeline-loads-several-streams.md)** (2026-12-12) — §2 the load modes: one Pipeline loads several Streams of one source, each in one of five Sync Modes, instead of one table in replace, merge or snapshot. Saving is approving, writing only into objects quvi created under the target DB Source's own account, a failed load leaving the target as it was, Pipeline Objects staying listed, and the source key kept as a DB Source password stay.

> Date: 2026-12-12
> Decision: quvi gains Pipeline, which loads data from an HTTP API or another DB Source into a target DB Source on a schedule. A System Admin's save of the definition is its approval, and runs of the saved definition write with no person present, under the target DB Source's own account, only into objects quvi created and keeps listed. Replace, merge (incremental) and snapshot (history) loads ship together.
> Rejected: a separate loading account per target — demo and customer sites alike would have to grant and deliver a second account, while the conversation's write account already bounds what any write may reach; a second approval by someone other than the saver (MC-I9's shape) — the save card already shows the whole definition to the person who confirms it, and the agent, not that person, is the one drafting; replace only in the first cut — history snapshots and incremental loads were asked for together.
> 영향 도메인: pipeline, sql_execution, db_connection, secret_at_rest, resources_version, quvibot, ui_glossary

## 1. Context

README "Where it is going" names building — fetching data, copying it, keeping its history — as the side quvi takes on
after asking, and names two sentences true until then: quvi creates nothing in the analysis-target database, and a write
does not run when there is no one to ask (SX-C6 row 5). The first user is the demo plane, whose separate loader of public
open-API data into demo DB Sources is to be retired. That loader writes with the same account conversation writes use,
so what protects its data there is approval and a nightly exact reload, not database grants.

## 2. Decision

- A Pipeline is a definition — source, mapping, target, load mode, schedule — owned by the deployment and worked on by a
  System Admin, on QuviBot as a setting area and on the Pipelines screen in the Resources bundle (DP-C1).
- Saving is approving: the agent drafts, its call raises a card showing the whole definition, and the System Admin's
  confirmation saves it. Any change is a new save (DP-I1).
- A run writes only into objects quvi created, under the target DB Source's own account, and a failed run leaves the
  target as it was (DP-I2, DP-I3). Everything quvi created stays listed and droppable (DP-I4).
- The source key is kept as a DB Source password is kept (DP-I9).

## 3. Why

A write nobody sees each night is safe only if a person answered for every statement it can issue. That holds when the
statements follow entirely from a definition a person confirmed and nothing a model writes at run time executes. The
remaining risk is the reload itself, which is why idempotence and leaving the previous table on failure are invariants,
not goals.

## 4. Consequences

- **`pipeline.md`** — new domain (DP).
- **`sql_execution.md`** — SX-C6 row 5 points to DP-A1: a Pipeline's run is not a write sent through that path.
- **`db_connection.md`** — DB-C10 notes that a Pipeline loads only into a DB Source with writes on (DP-I2).
- **`secret_at_rest.md`** — SEC-C1 gains the Pipeline source key row.
- **`resources_version.md`** — RV-I1 and RV-I4 cover Pipelines.
- **`quvibot.md`** — BOT-C43 lists Pipeline among areas with Resources Version history.
- **`ui_glossary.md`** — the `Pipeline` entry; the Agent entry no longer reserves the word.

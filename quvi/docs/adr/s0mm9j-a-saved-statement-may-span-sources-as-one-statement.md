# s0mm9j. A saved statement may span sources — a federated answer is saved as one statement and split on every run — Decision Record

> Date: 2026-11-05
> Decision: A report dataset or a Data Endpoint may hold a statement that reads Models of two or more DB Sources, as
>   long as each source's Models are read only inside their own CTE or subquery. The shared execution core splits it
>   into pieces on every run, as it does for Gold, and every piece passes the gate a single-source statement passes. A
>   turn's extraction·assembly answer is saved as such a statement: each load the assembly reads becomes a CTE named
>   by that load, with its extraction as the body, and the assembly follows unchanged. An answer that cannot be written
>   so is refused at save, with the reason.
> Rejected: keep federated datasets outside the rerun guarantee — the report Orchestrator then cannot build one page
>   from two sources except by joining in the page, and the agent repeats a refused call it has no next step for;
>   save the extraction·assembly sequence itself as a new dataset shape — a second saved form and a second runner,
>   and a parameter would need a mapping onto several statements, while one statement takes one binding as today;
>   allow it for Data Endpoints only — a report dataset and a Data Endpoint are the same saved statement run by the
>   same core, so the split would make one of them refuse what the other runs.
> 영향 도메인: federation · test_infrastructure

## 1. Context

Issue #2834: the report Orchestrator built a page showing sales (one DB Source) next to races (another) and called
CreateDataEndpoint with the AskData answer. The answer's final SQL read tables that turn had loaded into the substrate,
which exist only inside that turn, so every call failed; a hand-written SQL reading both sources' tables was refused by
source routing. No refusal said what to do instead, and the agent repeated the call.

FED-I13.1 had left federated datasets outside the rerun guarantee, on the ground that a report stores one statement
while federation's product is a statement sequence (FED-I17). Its Open question asked whether a sequence-shaped
dataset would ever run.

Meanwhile Gold had already gained the answer to that ground (TI-I87): a statement spanning sources is written as one
statement whose CTEs or subqueries read one source each, and it is split at those scopes, each piece running on its own
source and the rest in the substrate. The code mapping collection query shares the same split.

## 2. Decision

- The saved form stays one statement. A statement in the TI-I87 shape runs through the shared core, split into pieces.
  Every caller of that core gets it alike: report refresh, Data Endpoint calls, conditions that re-run a report
  statement.
- Every piece passes the same gate as a single-source report statement (Semantic Layer resolve, read-only judgment,
  Access Rule shaping). Row-level rules therefore apply at each extraction (FED-I16).
- A turn's answer is written into that shape at save: loads become CTEs named by their load names, extraction SQL as
  the bodies, assembly SQL unchanged. Load names avoid the Model namespace, so the split never mistakes them for Models.
  Every save path refuses a statement that reads load names it does not define.
- A split run puts its loads in a scope of its own and drops them at the end, leaving the calling turn's loads alone.
- Masking of the assembled result traces each column through the load lineage to its source column; a broken trace
  falls back to masking the column whole when the statement touched a sensitive column — the single-source rule.
- Parameters are bound into the one statement before it is split, so a value reaches every piece that names it.

## 3. Consequences

- A page can show two sources from one Data Endpoint, and change its period on each call.
- Each run loads every piece in full up to the slice budget; a piece over the budget refuses the run rather than
  returning a truncated table. Narrowing belongs in the pieces, which is also where a parameter should sit.
- An answer whose later extraction carries values copied from an earlier extraction's rows is saved as is; those
  values stay fixed while the earlier piece reads new data. This is left open in the federation spec.

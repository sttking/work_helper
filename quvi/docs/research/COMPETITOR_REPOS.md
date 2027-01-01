# Competitor and peer repositories

The open-source subset of what [`competitors/`](competitors/AGENTS.md) tracks: that directory holds *doc snapshots*, and this is the *source* for the vendors and peers that publish any. None of it is ours and none of it is kept — the repositories are read upstream, on demand.

## How they are read

[`competitors/repos.json`](competitors/repos.json) lists each repository with the commit it was last read at and the day. `scripts/competitor_repos.py` does the rest:

```sh
python3 docs/research/scripts/competitor_repos.py                  # every repo: last read, upstream head, MOVED
python3 docs/research/scripts/competitor_repos.py changes WrenAI   # log and diff --stat since the last read
python3 docs/research/scripts/competitor_repos.py path WrenAI      # a checkout to read code in (.tmp/ref/, disposable)
python3 docs/research/scripts/competitor_repos.py mark WrenAI      # read up to today's head — commit the ledger
python3 docs/research/scripts/competitor_repos.py add owner/name   # list one more, then give it a row below
```

The **MOVED** column is the point. A doc snapshot cannot tell you it has gone stale; a repository that advanced since the last read can. Two of the most useful findings here came from exactly that — Wren's May-2026 product-line split (810 files removed from `main`) and Denodo publishing an accuracy table one release behind its own tag — and neither was visible on the vendor's docs site.

The last-read commit is in the ledger, not in a clone, so "what moved" has one answer whichever machine or sandbox asks. The clone `changes` and `path` make is blobless — history and trees, file contents fetched as a diff or a checkout needs them — which is what keeps a set that is several GB as full clones readable from a fresh sandbox.

## What is here

**Open source end to end** — the code *is* the product.

| Repo | Upstream | License | Why |
|---|---|---|---|
| `WrenAI` | Canner/WrenAI | multi: `core/**`,`sdk/**`,`skills/**` Apache-2.0; `docs/**` CC BY 4.0 | Nearest runtime twin to QUVI — agent-writes-SQL. Absorbed the old `Canner/wren-engine` under `core/`. Open **core**: the paid tier is not here. |
| `cube` | cube-js/cube | Apache-2.0 (some MIT) | Cube **Core** semantic layer. Cube Cloud's MCP server is closed. |
| `dbt-core` | dbt-labs/dbt-core | Apache-2.0 | The transform engine + YAML/semantic spec. |
| `metricflow` | dbt-labs/metricflow | Apache-2.0 | The governed-metric engine dbt open-sourced (251218 archive entry). |
| `dbt-mcp` | dbt-labs/dbt-mcp | Apache-2.0 | Self-hosted MCP server — where `text_to_sql`/`execute_sql` ship beside `query_metrics`. |
| `unitycatalog` | unitycatalog/unitycatalog | Apache-2.0 | Databricks' catalog, open-sourced. The **only Databricks code that exists open**. |
| `ontobricks` | databrickslabs/ontobricks | NOASSERTION | Unity Catalog tables → a materialized knowledge graph. Databricks Labs, not the product. |
| `data-formulator` | microsoft/data-formulator | MIT | Microsoft Research's data agent, kept as **the migration pole**. Connectors do `External Source → Arrow → **Parquet**` into a local workspace at `MAX_IMPORT_ROWS = 2_000_000`, and `fetch_data_as_arrow()` forbids sending a query at all — *"Only source_table is supported (no raw query strings)"*. Read against `WrenAI`, which stores no rows. Surfaced via Azure AI Foundry Labs, so this is **MSR, not Fabric/Power BI**. |

**Open agent layer over a closed platform** — the SDK is open, the engine it talks to is licensed.
Anything read here is evidence about **the agent surface only**; platform behaviour stays doc-snapshot territory.

| Repo | Upstream | License | Why |
|---|---|---|---|
| `denodo-ai-sdk` | denodo/denodo-ai-sdk | Apache-2.0 | Text-to-VQL, DeepQuery, MCP, 16 endpoints. The Platform (engine, VQL, optimizer, policy layer) is **not** here. Default branch `public/9/dev`. |
| `denodocommunity-resources` | denodo/denodocommunity-resources | Apache-2.0 | Denodo's community monorepo — kept for **one directory**, `tools/denodo-aisdk-evaluator/`: the AI SDK Evaluator (BIRD-derived EX / cell-wise F1 / VES, gold VQL in an xlsx). The SDK repo never names it. 317 MB; only that path is read. |
| `alation-ai-agent-sdk` | Alation/alation-ai-agent-sdk | Apache-2.0 | 8 tools, 4 agents, MCP + LangChain packages. The catalog platform is not here. |
| `thoughtspot-mcp-server` | thoughtspot/mcp-server | NOASSERTION | The counter-architecture's **tool surface** — 13 tools, none of which accepts or returns SQL. `getAnswer` returns CSV. |
| `snowflake-semantic-model-generator` | Snowflake-Labs/semantic-model-generator | Apache-2.0 | Generates Cortex Analyst YAML — `dimensions:` / `time_dimensions:` / `measures:`. The metric/dimension axis in code. Last upstream push 2025-07. |
| `looker-sdk-codegen` | looker-open-source/sdk-codegen | MIT | The only Looker code. API/query model; Conversational Analytics itself is Google-side and closed. |
| `genai-toolbox` | googleapis/genai-toolbox | Apache-2.0 | **MCP Toolbox for Databases** — Google's open agent layer over 40+ engines it does and does not own. Kept for one comparison: `bigquery-execute-sql` (arbitrary agent-authored GoogleSQL) ships in the same catalog as `bigquery-conversational-analytics`, whose own doc says the API *"generates and executes SQL queries and Python code"*. The Looker side has no raw-SQL execution — `looker-query-sql` only *renders* the SQL the semantic model composes. The CA API itself is Google-side and closed. **1.5 GB clone.** |

**OSS peers, not vendors** — projects rather than products. Kept for the design comparison and for
where the open ecosystem's attention actually sits.

| Repo | Upstream | License | Why |
|---|---|---|---|
| `vanna` | vanna-ai/vanna | MIT | Largest OSS text-to-SQL by stars (~24k), RAG-trained on DDL/docs/SQL. **Archived upstream** after v2.0.2 (2026-02-02), with no notice or successor repo, while vanna.ai still sells Vanna Core as open source beside Cloud and Enterprise (read 2026-10-14). Read-only now, kept for the design comparison. |
| `DB-GPT` | eosphoros-ai/DB-GPT | MIT | ~20k stars, committed daily. The active centre of OSS NL2SQL, and outside the Anglophone vendor set. |
| `DB-GPT-Hub` | eosphoros-ai/DB-GPT-Hub | MIT | NL2SQL fine-tuning models and datasets — the `model_training` counterpart. |
| `defog-sql-eval` | defog-ai/sql-eval | Apache-2.0 | NL2SQL accuracy evaluation harness. |
| `defog-sqlcoder` | defog-ai/sqlcoder | Apache-2.0 | The NL2SQL model behind the 240130 archive entry. Frozen 2024-05 — kept as history, not as a live competitor. |

**Peers and standards** — a specification and its reference tooling, watched for movement and compared against;
not a vendor and not on a buyer's decision table (see *Peers and standards* in [competitors/AGENTS.md](competitors/AGENTS.md)).
A peer's snapshots sit under `competitors/<peer>/` and its comparison is a `thinking` issue.

| Repo | Upstream | License | Why |
|---|---|---|---|
| `ossie` | apache/ossie | Apache-2.0 | **Apache Ossie** (incubating; formerly Open Semantic Interchange) — the specification of a vendor-neutral semantic-model format, with its query-interface drafts, ontology layer, compliance cases, validator and Python SDK. Read `core-spec/spec.md` for the model document, `core-spec/expression_language.md` for the portable SQL subset and `core-spec/ossie-schema.json` for the machine-readable shape; `docs/spec_changes.md` is the curated record of merged changes and `ROADMAP.md` lists what is not yet in the schema. The version on `main` is a mutable development version (`0.3.0.dev0`), so a rename or a removed key is movement worth reading, not noise. ~7 MB. |
| `ossie-converters` | apache/ossie-converters | Apache-2.0 | Reference converters between Ossie and other semantic formats, one top-level directory each (Cube, dbt, Snowflake, Databricks, ThoughtSpot, Salesforce, Microsoft, GoodData, Palantir ontology and others), plus an `interop/` matrix that runs every registered pair. It pins `ossie` as a git submodule, so a commit that only moves the pointer is a spec movement seen from this side. A converter's README is where its losses are stated. ~10 MB. |

**Not listed (proprietary, doc snapshots only)**: palantir (`osdk-ts` is client libraries, not the platform),
snowflake *the platform*, databricks *the platform*, thoughtspot *the platform*, looker *the platform*.

## Reading rules that came out of using this

1. **Claims about repos, paths, licences and file layout are verifiable only against the repo.** A docs
   page that has not caught up with the code reads as confirmation.
2. **When a vendor is proprietary-with-an-open-SDK, the SDK repo is the cheapest true statement of the
   agent's tool surface** — and the fastest way to find that the marketing page named the wrong agent.
   Read it on capture day, not later.
3. **An open-core vendor's OSS surface is a marketing surface for the free tier.** Absence there is
   evidence about packaging, never about the company.
4. Say which layer a read is about. For the middle table, the answer is always "the agent, not the engine."
5. **A capability absent from a vendor's product repo may just live in another of their repos — search the org, not the repo.**
   Denodo's evaluation harness is in `denodocommunity-resources`, and the word "evaluator" appears nowhere in `denodo-ai-sdk`.
   Read against rule 1 this is the other direction: the repo can under-report the vendor exactly as the docs can over-report it.

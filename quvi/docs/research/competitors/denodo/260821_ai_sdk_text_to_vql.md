# Denodo AI SDK — text-to-VQL over the virtualization layer

## Overview
- **Vendor**: Denodo
- **Product**: Denodo AI SDK (open source) / Denodo Platform 9.x
- **Subsystem**: nl-to-query generation
- **Doc URL**: https://github.com/denodo/denodo-ai-sdk (branch `public/9/dev`, README) — with https://www.denodo.com/en/solutions/by-capability/ai-software-development-kit and https://community.denodo.com/docs/html/document/denodoconnects/latest/en/Denodo%20AI%20SDK%20-%20User%20Manual
- **Repo clone**: `~/src/ref/denodo-ai-sdk`, `public/9/dev` @ `d7f8da5c`, tagged **`v1.3-ga`** (2026-08-20)
- **Repo re-read**: `public/9/dev` @ `891d83e`, tagged **`public_v1_4`** (v1.4, 2026-10-01), on the 2026-10-03 `competitor-sync` — MCP tool surface below. Re-read at `00fd84d`, tagged **`public_v1_5`** (v1.5, 2026-11-20), on the 2026-11-21 `competitor-sync`: `vql_rules.py` (still 266 lines), the `vql_fixer/` prompts, the endpoint list and the three MCP tools are unchanged
- **Captured at**: 2026-08-21
- **Topics**: text-to-VQL, data virtualization, metadata search RAG, DeepQuery Agent, model-agnostic, vector-store-agnostic, Ollama, MCP, federation, composer

## Summary
**Denodo is the third architectural family this directory has met, and the nearest live instance of the IR bet decided at `docs/spec/nl2sql_runtime.md`.** It is a data-virtualization vendor — the product's whole existence is a single logical query surface over sources that stay where they are, on-prem, in cloud, in SaaS — and its agent layer generates **VQL**, Denodo's own query language, against that virtual layer rather than the customer's native dialect. The README states the function without hedging: *"Automatically translates natural language questions into Denodo Virtual Query Language (VQL), allowing AI agents to query the Denodo Platform directly without manual SQL/VQL coding."*

The SDK ships four things: **Text-to-VQL**, **Metadata Search (RAG)** (vectorized technical and business metadata, searched semantically), a **DeepQuery Agent** that *"orchestrates complex multi-step tasks combining metadata discovery with live data extraction,"* and a sample chatbot. It advertises itself as **"Model & Vector Store Agnostic"** and backs that with an unusually long provider list — **OpenAI, AzureOpenAI, Bedrock, Google, GoogleAIStudio, Anthropic, NVIDIA, Groq, Ollama, Mistral, SambaNova, OpenRouter** for generation, and OpenAI (`text-embedding-3-large` recommended), AzureOpenAI, Bedrock, Google, Ollama, Mistral, NVIDIA, GoogleAIStudio for embeddings. **Ollama on both lists is the load-bearing detail**: a fully local model path is a shipped, documented configuration, not a special-case deployment.

The consequence for reading this vendor: the generated artifact is an IR. VQL is executable, but it is executable *by Denodo*, and Denodo's optimizer decides what gets pushed down to which source. The agent never writes Oracle or Snowflake dialect.

> 📌 **Read against the repo clone the same day.** The user's question — *"Denodo is open source, why is it not in `~/ref`?"* — turned out to be half right, and the half that is wrong is the important one: **the Denodo Platform is proprietary; only the AI SDK is open source (Apache-2.0).** The SDK is now cloned, and reading it added the endpoint surface, the vector-store list and the licence, none of which the doc pages state. It also confirmed the SDK is the *agent layer on top of a licensed engine* — so anything read there is evidence about the agent, never about the Platform.

## Snapshot context
Captured on the user's call after a competitor sweep found this directory had no vendor from the data-virtualization lineage, while [competitors/AGENTS.md](../AGENTS.md) was carrying an explicit open question — whether the two-family split (BI-lineage composers vs. LLM-era catalogs) *"should be tested against a vendor in neither camp."* Denodo is that vendor. It is not a BI tool and not a catalog; it owns an execution engine and a query language, which is a combination none of the previous eight vendors has.

Selected against the rule this directory uses: capture what tests a specific product section. Three are in scope here — `docs/spec/federation.md`, `docs/spec/nl2sql_runtime.md`, and the raw-SQL-vs-IR decision recorded across `docs/research/competitors/COMPARISONS.md`.

## Key Insights

### The four shipped components
| Component | What the README says it does |
|---|---|
| **Text-to-VQL** | translates NL questions into VQL, no manual SQL/VQL coding |
| **Metadata Search (RAG)** | vectorizes and semantically searches technical *and business* metadata |
| **DeepQuery Agent** | *"orchestrates complex tasks, crafting a multi-step execution plan by combining metadata discovery with live VQL data extraction"* |
| **Sample chatbot** | reference app; config at `sample_chatbot/chatbot_config.env`, API config at `api/utils/sdk_config.env` |

### VQL is a real IR, and that is the whole comparison
Denodo's agent targets an intermediate representation, compiled downstream — with one property that makes the bet far more defensible than an IR over somebody else's database: **Denodo owns the execution engine the IR targets.** VQL runs on Denodo's own optimizer, which then decides the pushdown. An IR whose runtime you control is not the same bet as an IR whose runtime you do not.

The question this decides: whether the agent targets an IR or writes raw SQL, and — the part that decides the first — who runs what it writes. An IR over a runtime you do not own means maintaining a compiler per dialect; a normalized surface is what that compiler buys. → `docs/spec/nl2sql_runtime.md`, `docs/research/competitors/COMPARISONS.md`.

### What an IR costs, in the vendor's own repo — 266 lines of grammar and a clause-level repair layer

The clone makes the bill for VQL visible, and it is the most concrete artifact in this capture. `api/prompts/vql_rules/vql_rules.py` is a **single 266-line (8.6 KB) string of hand-written grammar rules**, injected into generation *and* re-injected into repair. It is numbered 1 through 11 — with **no rule 10**, a gap in a hand-maintained list.

What those rules have to teach the model: view names must be written `"database"."view"` and every column and alias double-quoted; the full simple-type list including `vector<double, N>` plus compound `register`/`array` types with worked `[STRUCT]`/`[ARRAY]` access examples; strings take single quotes and escape by doubling; four string functions spelled out by hand (`SUBSTR` is 1-indexed and its length *includes* the index character, `CONCAT` requires 2+ arguments, `LEN`, `POSITION(needle IN haystack)`); subqueries and CTEs are not allowed in `HAVING`; where `LIMIT`/`FETCH` may and may not appear; `NULLS LAST` is invalid in `ORDER BY`; an aggregate in `ORDER BY` must go through a projected alias; and views with `[OBLIGATORY]` columns can only be queried by filtering those columns with `=` or `IN` on concrete values — never `IS NOT NULL`, never a range — *"This restriction cannot be bypassed."* The file ends on an `{EXTRA_RESTRICTIONS}` placeholder, so a deployment can staple more rules on top.

Two details in there are sharper than the size.

**The grammar is not stable across the vendor's own engine versions.** Rule 7, having just specified where `LIMIT`/`FETCH` are legal, adds: *"Some versions of Denodo do not accept LIMIT or FETCH in any subquery. If your VQL fails for that reason, rewrite to an equivalent query without LIMIT or FETCH in any subquery by using `ROW_NUMBER()`."* Owning the runtime an IR targets is not the same as that runtime being uniform — the prompt is carrying a version-conditional workaround.

**There is a repair layer below generation, and two of its prompts are dedicated to single clauses.** `api/prompts/vql_fixer/` holds `query_fixer.py` (re-injects the entire rule set, the schema, the original query explanation and the execution error, and is instructed to answer `<vql>NONE</vql>` when the failure is not a query problem), `query_reviewer.py`, and then `fix_limit.py` and `fix_offset.py` — each a whole prompt for one construct, and each written in the first person of the engine: *"my SQL engine doesn't allow LIMIT or FETCH to be used inside a subquery"*, *"doesn't allow LIMIT OFFSET, only LIMIT"* — both resolving to the same instruction, use `ROW_NUMBER()`.

> **v1.5 (2026-11-20) changed what the fixer is shown.** `make_fixer_conversation` now builds its schema from *"Same views query_to_vql received,"* where it matched view names against the failed VQL; the code comment gives the reason: *"Matching view names against the failed VQL drops views the fixer still needs, and a short name can match inside a longer one."* The release note: *"Fixed the query fixer so it receives the same views that were sent to VQL generation."*

### Model-agnostic, including locally
Twelve generation providers and eight embedding providers, with **Ollama in both lists**. Combined with the GenAI FAQ's *"The client holds the sole responsibility for selecting its LLM,"* the SDK's stance is that the model is the customer's problem and the SDK's job is everything around it. That is the same division of labour Wren AI OSS draws — but where Wren's OSS package ships **no LLM dependency at all** and cannot call a model, Denodo ships the client and the provider matrix. Denodo owns the loop; Wren OSS hands it to the caller.

### The endpoint surface, from the repo (16 endpoints)
`api/endpoints/` is the actual tool list, and it is more differentiated than the doc pages suggest:

| Group | Endpoints |
|---|---|
| Answering | `answerQuestion`, `answerDataQuestion`, `answerMetadataQuestion`, `answerQuestionUsingViews`, and streaming variants of the last two |
| Deep research | `deepQuery`, `generateDeepQueryReport` (also `skills/deepquery`) |
| Execution | **`executeVQL`** |
| Catalog | `getMetadata`, `deleteMetadata`, `similaritySearch`, `getVectorDBInfo`, `getAISDKInfo` |
| Permissions | **`getUserPermissions`** |

Two of these are worth naming. **`answerDataQuestion` and `answerMetadataQuestion` are separate endpoints** — Denodo routes "what does the data say" and "what is in the schema" as different jobs with different pipelines; whether both go through one agent loop is decided at `docs/spec/nl2sql_runtime.md`. And **`executeVQL` is a raw-query escape hatch that already ships** — but it takes *VQL*, not the source's native dialect, so the falsification condition in read (4) below is **not** met by it.

> **v1.4 (2026-10-01) put `execute_vql` on the MCP surface, in the outside agent's hands.** Through v1.3 the MCP server offered `data_agent` (a natural-language request, answered end to end) and `metadata_search`. v1.4 replaces `data_agent` with **`generate_vql`** (NL in, one VQL generated *and executed*) and **`execute_vql`**, which takes a `vql` string the calling agent supplies. Its description scopes it by request, not by code — *"Execute only: a previously generated VQL… a small edit to a previously generated VQL (for example changing a filter, ORDER BY or LIMIT)… an exploratory query"* — and the handler passes the string straight to `executeVQL` under the caller's credentials. Two further facts from the same file: the new **AI Spaces** (named database + tag sets with their own `/space/{name}/mcp` endpoints) scope `generate_vql` and `metadata_search`, but `execute_vql` applies no space filter, so a Space narrows what is *retrieved*, not what may *run*; and the release note says the split shipped *"in both chatbot and MCP server"* while `generate_graph` exists only in the sample chatbot — the MCP server has three tools. Endpoints added to the table above in 1.4: `generateVQL`, `generateGraph`, `setAISDKConfig`; `answerQuestionUsingViews` and its streaming twin are deprecated.

### Vector store: four options, all self-hostable
`api/utils/sdk_config.env.example` declares `## Available: Chroma, PGVector, OpenSearch, Oracle` with `VECTOR_STORE=Chroma` as the default. Combined with **Ollama on both provider lists** — generation, and embeddings at `qwen3-embedding:8b` — the SDK has a complete no-egress configuration: local model, local embeddings, local vector store. That is a documented default path, not a hardened variant.

### Business metadata is in the retrieval corpus, not beside it
Metadata Search is described as covering *"technical/business metadata"* in one index. There is no separate "semantic model authoring" step in the SDK's own component list — the vectorized catalog *is* the grounding, with view tagging in the Data Marketplace as the curation surface (see [GenAI governance and deployment](260821_genai_governance_deployment.md)).

## Practical Takeaways
- **A vendor that owns the execution engine can afford an IR that a vendor without one cannot.** Before citing any IR's deprecation as evidence that IRs lose, check who runs the IR.
- **An IR's carrying cost is legible as prompt assets**, and here it is 266 lines of authored grammar plus a clause-level repair layer — a measurable version of a cost usually argued in the abstract.
- Twelve LLM providers with a local option is a procurement feature, not an engineering one — it removes the model from the security review.
- "Model & Vector Store Agnostic" as a headline claim is a tell that the vendor's value is asserted to be in the context assembly, not the generation.

## Related Posts
- [AI SDK Evaluator and the published benchmark](260821_ai_sdk_evaluator_benchmark.md)
- [GenAI governance and where the SDK runs](260821_genai_governance_deployment.md)

## Competitive read

**(1) ⭐ The open question in [AGENTS.md](../AGENTS.md) is answered, and the two-family split needs a third row.** The recorded split is: BI-lineage semantic layers (dbt/Cube/LookML/Palantir) bind metric/dimension roles *because they compose the SQL*; LLM-era catalogs (Snowflake/Databricks/Wren) leave it optional *because the agent writes the SQL*. Denodo fits neither. It composes — the agent emits VQL, and Denodo's optimizer produces the native queries — **but it composes into a query language it executes itself**, which is a different thing from Looker composing into a LookML query or Cube constraining projection. The split's underlying entailment ("binding follows from composing") should be restated as **binding follows from owning the runtime**, with Denodo as the case that separates the two.

**(2) Cross-source work is done by never letting the dialect reach the agent.** Denodo's agent writes one language, and the optimizer produces the native queries — the cost is owning a query engine, and what it buys is one surface. The alternative shape does the same job by telling the agent which dialect to write per source and holding the sides together somewhere else. **Both are shipped; they are not the same product decision made twice** — and the IR decision and the federation design turn out to be one decision, not two: declining the engine is what makes an IR incoherent, and what makes per-source dialect the only remaining route. The question: how cross-source work is executed, and whether the IR decision and the federation design are stated as one decision. → `docs/spec/federation.md`, `docs/spec/nl2sql_runtime.md`.

**(3) Deployability is not a contrast here.** The on-prem contrast this directory has drawn against cloud-native competitors does not run: Denodo's entire installed base is hybrid and on-prem estates, and the SDK documents a local-model path (Ollama, both generation and embeddings) — exactly as [the Wren Enterprise Plus correction](../wrenai/260820_commercial_agentic_mode.md) established for Wren. What remains is the seam: Denodo requires the customer's sources to be modeled as Denodo views first. The question: whether the agent surface can run inside the customer's network, and whether the customer's databases must be remodeled before the agent can reach them. → `README.md`.

**(4) The falsification condition to watch, now stated against the repo.** If Denodo ships a raw-**native**-SQL path — the agent writing Snowflake or Oracle dialect for shapes VQL cannot express or the optimizer cannot push down — that is the signal this directory set for [ThoughtSpot](../thoughtspot/260814_spotter_semantic_layer.md): the composer conceding what it cannot cover. **`executeVQL` is not it.** It is an escape hatch *within* the composed language, which leaves every guarantee the composer buys — policy inheritance included — intact. The condition remains unmet, and the repo makes it checkable rather than inferable: watch `api/endpoints/` for an execute-native or passthrough endpoint. **Re-checked 2026-10-03 at `public_v1_4` and 2026-11-21 at `public_v1_5`: still unmet** (no endpoint added in 1.5, and the MCP server still has three tools). The 1.4 change moved agent-written queries onto the MCP surface (`execute_vql`), but the language is still VQL and every statement still runs through the engine under the caller's credentials — the generate-beside-execute pairing [dbt's MCP server](../dbt/260814_mcp_server_tools.md) ships as `text_to_sql`/`execute_sql`, but inside the composed language, so it is not the composer's concession.

**(5) A read that only the clone could produce.** `getUserPermissions` is an endpoint, so the agent can *ask what the caller may see* before planning. **Denodo's agent can plan against the permission set.** The question: whether the agent knows the permission set at planning time, or the knowledge lives outside the product by design and the agent discovers refusals at execution — and whether an agent that knows the permission set produces better refusals than one that discovers them, which is an open empirical question nothing captured here answers. → `docs/spec/proxy.md`, `docs/spec/access_shaping.md`.

**(6) ⭐ The repo itemizes where the burden lands when you take the IR bet.** The parties who must read a private grammar are the generating model, the agent that adjudicates failures, and the customer's operator. In Denodo's repo, `vql_rules.py` is the first party's share — authored by hand and version-conditional — and `vql_fixer/`, with a whole prompt per clause, is the failure-adjudication share paid by the vendor instead of the customer, which is exactly what owning the engine buys. What Denodo does *not* have to pay is the raw-SQL bill: the agent writing N native dialects and the reader being handed N dialects to verify. **Neither architecture escapes the grammar tax — they route it to different payers.** A vendor that owns the runtime can carry its own grammar; one running on somebody else's DBMS would bill the whole cost to the customer's operator and to its own failure-adjudicating agent. The question: which parties must read the query language, and who pays for teaching it to them. Note the honest limit on this read: it does not show that Denodo's payers are struggling, only that the invoice is itemized in an open repo — and a raw-SQL architecture's counterpart invoice (per-source authoring, per-dialect verification burden) has no such public itemization to compare against. → `docs/spec/nl2sql_runtime.md`.

**A caution against over-reading (6).** It would be easy to turn 266 lines of prompt into *"IRs are expensive, therefore raw SQL wins."* The rules file is not overhead measured against zero — a raw-SQL agent also carries prompt instruction, and a curated catalog's context can run far larger than 8.6 KB. The difference that matters is **whose grammar**: rules for a language the model has seen in bulk are corrections at the margin, while rules for a language only this vendor speaks must carry the whole grammar, keep pace with the engine's versions, and be re-taught to every party that reads a failed query. That is the claim; the line count is an illustration of it, not a proof.

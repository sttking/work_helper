# Conversational Analytics API — data agents over BigQuery, Looker and the operational databases

## Overview
- **Vendor**: Google Cloud
- **Product**: Conversational Analytics API (Gemini for Google Cloud) — `geminidataanalytics.googleapis.com`
- **Subsystem**: conversational-analytics-api
- **Doc URL**: https://docs.cloud.google.com/gemini/data-agents/conversational-analytics-api/overview — with the [FAQ](https://docs.cloud.google.com/gemini/data-agents/conversational-analytics-api/frequently-asked-questions), the [HTTP/Python build guide](https://docs.cloud.google.com/gemini/data-agents/conversational-analytics-api/build-agent-http) and the [release notes](https://docs.cloud.google.com/gemini/data-agents/conversational-analytics-api/release-notes)
- **Repo clone**: `~/src/ref/genai-toolbox` — googleapis/genai-toolbox (**MCP Toolbox for Databases**), Apache-2.0, `main` @ `2e769343332` (2026-08-21). The CA API itself is closed; this is Google's open agent layer.
- **Captured at**: 2026-08-21
- **Topics**: Conversational Analytics API, data agents, generatedSql, multi-source binding, stateful/stateless chat, THOUGHT messages, Python code interpreter sandbox, data residency, A2A protocol, GA 2026-06-23

## Summary
**This is the Google product that generates SQL, and it is not the one this directory has on file.** The corpus holds [Conversational Analytics *in Looker*](../looker/260814_conversational_analytics_overview.md), recorded as *"the purest composer — it does not generate SQL."* The Conversational Analytics **API** is a different surface of the same product family, reached at `geminidataanalytics.googleapis.com`: *"Developers can use the Conversational Analytics API, which is accessed through `geminidataanalytics.googleapis.com` or regional endpoints, to build an artificial intelligence (AI)-powered chat interface, or data agent."*

Its data sources are **BigQuery, Looker, Data Studio, AlloyDB, Spanner (GoogleSQL) and Cloud SQL** — and *the architecture changes with the source*. The FAQ states both bindings in one sentence: natural-language answers *"aren't deterministic,"* but *"for a specific data-seeking question, the underlying generated query (**SQL or Looker query**) is expected to be deterministic. The data that's retrieved should be the same, assuming that the underlying data hasn't changed."* Against Looker the agent composes a Looker query; against BigQuery and the databases it **writes SQL**, and the API hands that SQL back to the caller in a wire field named **`generatedSql`**.

Timeline from the release notes: **GA for BigQuery and Looker on 2026-06-23** (v1 REST endpoints, data residency via regional/multi-regional endpoints, CMEK, VPC Service Controls, Cloud Audit Logs, `big_query_max_billed_bytes`, source citation, custom UDFs, matched-query indication, A2A protocol in Preview, BigQuery Graph chat in Preview). **AlloyDB / Cloud SQL (MySQL, PostgreSQL) / Spanner arrived 2026-03-30 in Preview.** Lakehouse tables (Apache Iceberg REST catalog, federated external catalogs, four-part P.C.N.T syntax) on 2026-04-16.

> ⚠️ **The name is a trap, and it is the reason this vendor got its own directory.** `competitors/looker/` describes a system that structurally cannot emit SQL; `competitors/google/` describes one that does. Reading the first against a Google competitor — as would have happened in the PoC that prompted this capture — argues the opposite of the truth.

> 📌 **Confirmed against Google's own repo the same day.** `genai-toolbox`'s doc for the `bigquery-conversational-analytics` tool states the mechanism without hedging: *"The API uses a GenAI agent to understand the question, generate and execute SQL queries and Python code, and formulate an answer. This function returns a detailed, sequential log of this entire process, which includes any generated SQL or Python code, the data retrieved, and the final text answer."* This is the vendor describing its own product as SQL-generating, in code, not in marketing copy.

## Snapshot context
Captured because a live competitive PoC put **Databricks, Snowflake and Google** in the same room, and the Google entrant was a BigQuery-bound data agent, not Looker. The directory held only the Looker snapshot, whose Competitive read is built entirely on *"it never touches SQL."*

Filed under a new `google/` vendor rather than under `looker/` on purpose: the two are different bindings of one product family, and nesting the SQL-generating one under the composer's directory would preserve exactly the confusion this capture exists to remove. `competitors/looker/` stays as-is and remains accurate about Looker.

## Key Insights

### ⭐ One vendor, one model, two bindings — decided by the data source, not by conviction
Google ships the composer and the raw-SQL agent **simultaneously, from the same API, powered by the same model**. Bind a data agent to Looker and the model selects fields for LookML to compile; bind it to BigQuery and the model writes SQL that BigQuery executes. Nothing about the vendor's belief changed between the two — only what sits between the agent and the data.

This is the nearest thing to a controlled experiment the directory has: every other cross-vendor comparison confounds architecture with company, lineage and installed base.

### The generated SQL is part of the contract
`generatedSql` is a field in the streamed response, rendered by the sample client as *"SQL generated"* followed by the statement. The API is not hiding the query behind an answer — the caller receives the SQL, the schema it resolved against, the data, and a chart config.

### The stream carries the reasoning as first-class message types
Text messages arrive typed: `THOUGHT` (agent reasoning, `parts[0]` summary + `parts[1]` full text), `PROGRESS` (action status, Looker only), and `FINAL_RESPONSE`. Structured messages are `schema`, `data` and `chart`. The February 2026 note records `THOUGHT` being extended to BigQuery — reasoning exposure was added, not designed in.

### Python analysis runs in a Google-managed sandbox, and the docs tell you not to run it yourself
Advanced analysis is opt-in per request: `"options": {"analysis": {"python": {"enabled": True}}}`. The documentation warns that *"the Python code that data agents return is designed to execute within a secure, Google-managed sandbox"* and that production callers should not execute the returned code locally. So the agent's tool set is *"SQL, Python, and visualization libraries."*

### Stateful and stateless are both first-class
Stateful: *"Google Cloud stores and manages the conversation history."* Stateless: *"your application must manage and provide the conversation history with each request."* The choice is the caller's, not the product's.

### Three automatic retries, and the exception is telling
Known limitations record a **maximum of 3 automatic retry attempts per failed query**, *skipped for authentication and permission errors*. A permission failure is not treated as something to retry into — it terminates.

### Data residency yes; customer-run models no
*"The Conversational Analytics API supports data residency. To control where your data is processed and stored, specify a regional or multi-regional service endpoint when making API requests."* That is residency inside Google Cloud. There is no BYO-LLM path, no self-hosted deployment, and the endpoint is a Google API hostname.

### The tool catalog draws the same line the API does
Google's MCP Toolbox (`~/src/ref/genai-toolbox`, 51 source families under `internal/tools/`) puts **`bigquery-execute-sql`** — *"executes a SQL statement against BigQuery,"* taking an arbitrary `sql` parameter plus an optional `dry_run` — in the same catalog as `bigquery-conversational-analytics`, alongside `bigquery-sql`, `bigquery-search-catalog`, `bigquery-forecast` and `bigquery-analyze-contribution`. **The Looker side has no equivalent**: of the 56 Looker tools, none executes caller-supplied SQL, and `looker-query-sql` *"generates a sql query using the Looker semantic model"* from `model`/`explore`/`fields` — it renders what the composer produced rather than accepting what an agent wrote.

### The Gemini caveat again
*"Gemini for Google Cloud products can generate output that seems plausible but is factually incorrect. We recommend that you validate all output."* Identical wording to the Looker page — same disclaimer over the opposite architecture.

## Practical Takeaways
- The composer/raw-SQL split is not a vendor property. Ask *what sits between the agent and the data* before classifying any competitor by its company name.
- Returning `generatedSql` on the wire is a position on verification: Google's answer to "how do I check this" is "here is the SQL." That answer is available only to someone who reads SQL.
- Reasoning traces (`THOUGHT`) shipped as a product feature at two vendors now, on the theory that showing the agent's account of its own work builds trust. It is an *LLM narration* of what happened, not a derivation from the artifact that ran.
- A retry budget of 3, with permission errors excluded, is a published number to compare any retry loop against — `docs/spec/nl2sql_runtime.md`.

## Related Posts
- [Conversational Analytics in Looker overview](../looker/260814_conversational_analytics_overview.md)
- [LookML terms and concepts](../looker/260814_lookml_terms_and_concepts.md)
- [Spotter semantic layer (ThoughtSpot)](../thoughtspot/260814_spotter_semantic_layer.md)
- [Cortex Analyst overview (Snowflake)](../snowflake/260814_cortex_analyst_overview.md)
- [Denodo AI SDK — text-to-VQL](../denodo/260821_ai_sdk_text_to_vql.md)

## Competitive read

**(1) ⭐ This directory's most-cited finding has to be re-stated.** [AGENTS.md](../AGENTS.md) records Looker as a second live counter-case from a different lineage — *"two vendors, two lineages, same architecture"* — making the composer the BI-native default and the raw-SQL agent the deviation. **The second lineage is not Google — it is LookML.** The same vendor, through the same API, with the same model, writes raw SQL the moment the data source is a warehouse instead of a modeled BI layer. So the two standing counter-cases are ThoughtSpot and *the Looker binding*, not ThoughtSpot and *Google*; and Google is simultaneously the largest vendor to date shipping a raw-SQL agent over a warehouse. The sentence about where the burden of proof sits still stands for the composer as a class — but the class is smaller than this file has been counting. The question: whether the composer is the default and the raw-SQL agent the deviation, and how many independent lineages the counter-case counts. → `docs/spec/nl2sql_runtime.md`.

**(2) ⭐ It sharpens the rule Denodo forced open, and this time with the confound removed.** [Denodo](../denodo/260821_ai_sdk_text_to_vql.md) moved the recorded entailment from *"binding follows from composing"* to *"binding follows from owning the runtime."* Google supplies the missing control: **binding follows from whether a semantic runtime already stands between the agent and the data.** Where one does (LookML, Denodo's virtual layer), the vendor composes into it; where none does (BigQuery, AlloyDB, Spanner), the same vendor writes dialect SQL. The question: whether the product owns an engine — and, where it declines to, whether the raw-SQL agent *follows* from having nothing to compose into, rather than being chosen against the field. → `README.md`, `docs/spec/nl2sql_runtime.md`.

**(3) Verification is `generatedSql` plus a `THOUGHT` narration** — the artifact and the model's account of it. `generatedSql` is exact and always available; it is also readable only by someone who reads SQL, and `THOUGHT` is narration rather than derivation from the artifact that ran. The question: whether raw SQL is a verification instrument for a non-developer, and what is traded — exactness for readability — when the trust surface is instead a static decomposition of the executed SQL that flags what does not fit. Whichever way that trade runs, it should be stated in that order. → `docs/spec/query_breakdown.md`.

**(4) Deployability — the concession does not run here, and this is the clean case.** The directory conceded on-prem far too cheaply three times ([Wren withdrawn, Alation false, Denodo established](../AGENTS.md)). Google fails both of the two questions that entry says to ask, in writing: the agent surface is a Google API hostname, and there is no path to run a model inside the customer's network. Data residency selects a Google region; it is not deployment. The question: whether the agent surface can run inside the customer's network at all — against Google it is checkable from the vendor's own docs, and the same is true of the other two vendors in that PoC. → `README.md`.

**(5) The repo settles the binding rule at the tool-surface level, and it is the cheapest evidence in the batch.** [dbt's MCP server](../dbt/260814_mcp_server_tools.md) is recorded here as *"the strongest counter-evidence to the composer, from the composer camp itself"* — `text_to_sql` and `execute_sql` shipping to the same agent as `query_metrics`. Google's toolbox is the same shape with the *asymmetry preserved*: arbitrary SQL execution exists for BigQuery and does not exist for Looker. A vendor's tool list is a harder artifact to argue with than its architecture diagrams, and here it says the same thing as (2) — **the binding follows the source, and where a semantic runtime stands in the way there is no raw-SQL door at all.**

**(6) The retry loop is bounded, and a permission error is never retried into.** Three automatic retries per failed query, with authentication and permission errors excluded. The question: how the loop is bounded — an iteration cap, validation strength, exploration budget — and whether self-repair is separated from self-judgment. A bounded retry that excludes permission errors is normal engineering; the sanity check is that the bound is there at all. → `docs/spec/nl2sql_runtime.md`, `docs/spec/suggestion.md`.

# Semantic layer

## Overview
- **Vendor**: ThoughtSpot
- **Product**: ThoughtSpot Cloud
- **Subsystem**: semantic-layer
- **Doc URL**: https://docs.thoughtspot.com/cloud/26.6.0.cl/semantic-layer
- **Captured at**: 2026-08-14
- **Repo cross-read**: `~/src/ref/thoughtspot-mcp-server` @ `9dad8b5` (2026-08-20), added 2026-08-21 to name the query artifact the docs page leaves unnamed
- **Repo re-read**: `thoughtspot-mcp-server` @ `b038954` (2026-10-02), on the 2026-10-03 `competitor-sync` — the SQL-absence claim re-verified and the model-authoring tools added below
- **Repo re-read**: `thoughtspot-mcp-server` @ `190b271` (2026-10-15), on the 2026-10-17 `competitor-sync` — the SQL-absence claim re-verified after the dashboard-designer tools
- **Repo re-read**: `thoughtspot-mcp-server` @ `6b1a399` (2026-11-04), on the 2026-11-06 `competitor-sync` — the SQL-absence claim re-verified after `get_data` began serving Analytics Agent answers
- **Repo re-read**: `thoughtspot-mcp-server` @ `13750ba`, on the 2026-11-19 `competitor-sync` — the SQL-absence claim re-verified after the SpotterX response format; earlier at `820bf16` (2026-11-08) after the SpotterX session path
- **Repo re-read**: `thoughtspot-mcp-server` @ `b419c76` (2026-11-12), on the 2026-11-14 `competitor-sync` — the SQL-absence claim re-verified after `search_objects` stopped naming sage tokens; again at `2b2911a` (2026-12-07), on the 2026-12-08 `competitor-sync`, after the tool descriptions told the agent to let the Analytics Agent pick the data source; again at `c321694`, on the 2026-12-30 `competitor-sync`, after Analysts
- **Topics**: Spotter Semantics, deterministic query generation, no-text-to-SQL, applied modeling semantics, galaxy schema, row-level security, dbt MetricFlow, Snowflake Semantic Views

## Summary
ThoughtSpot's statement of architectural position, and the reason this vendor belongs in the corpus: **it claims not to do text-to-SQL at all.** "Rather than letting an LLM hallucinate SQL, ThoughtSpot uses **proprietary, database-specific query generation**" — the LLM resolves intent against a governed semantic model and a deterministic engine emits the query. Join logic, filters and aggregations are "enforced, not assumed." The page also documents import paths from external semantic layers (Snowflake Semantic Views, dbt MetricFlow).

## Snapshot context
The first ThoughtSpot primary doc in this archive, which until now held exactly one ThoughtSpot item — the 2024-11 *Introducing Spotter* blog post in `nl2sql/`. Where [Optimize your data model](260814_spotter_model_optimization.md) and [AI Context](260814_spotter_ai_context.md) cover what a curator authors, this page states what the runtime does with it.

## Key Insights

### The architectural claim
> **"Rather than letting an LLM hallucinate SQL, ThoughtSpot uses proprietary, database-specific query generation."**

> **"The agentic semantic layer is not a feature bolted onto ThoughtSpot — it is the architecture."**

Query generation is presented as **deterministic, not probabilistic**. The LLM's job is intent resolution against a structured representation; emitting the query is the engine's job.

### What the model is consulted for
> "When Spotter receives a natural language question, it doesn't just pattern-match against column names. It consults a structured representation of your business — metric definitions, join logic, fiscal calendars, row-level security rules, AI context."

- **"Join logic, filters, and aggregations are enforced, not assumed."**
- Handles "Galaxy & multi-star schemas" through applied modeling semantics.
- Row- and column-level security are enforced in the same layer, so "users see only authorized data."

### The framing argument
> "The AI might be answering the wrong question. Not because it misheard you. Because it doesn't **know** your business."

> "Spotter Semantics is ThoughtSpot's governed, AI-native semantic foundation — enabling agentic AI to translate natural-language intent into queries grounded in approved business definitions."

A semantic layer is defined as "a structured translation layer that sits between your raw data and the systems that query it," encoding business meaning as governed, agreed-upon definitions.

### Interoperability with other vendors' semantic layers
- "Integrate with Snowflake Semantic Views"
- "Integrate with dbt MetricFlow"
- A model authored in an external tool can be imported rather than re-authored.

### What the page does not say
It does not name the objects of its own semantic layer (Connection, Table, Model, Worksheet, Formula, Join) or explain how joins are declared — only that they are enforced. No numeric limits.

### What the IR actually is — named from the repo, not the docs (added 2026-08-21)

The page above says query generation is deterministic and "database-specific" but never names the artifact the LLM produces. **ThoughtSpot's own MCP server does**, and it is a two-layer answer.

- **sage tokens are the query IR.** In `src/servers/tool-definitions.ts` the `query` field of a search result is described as *"For an Answer/viz: the sage/TML query tokens that define it (e.g. `'sales by region monthly'`)"* — and the GraphQL layer comments the same field as *"Human-readable sage/TML tokens; surfaced as the query field for answers."* This is ThoughtSpot's long-standing search-token language: an Answer **is** its token string, and the SQL is generated downstream from it against the governed model.
- **TML is the object serialization.** The service exports an unsaved answer's TML (ThoughtSpot Modeling Language, the YAML "as-code" form) and assembles Liveboards out of those TML fragments. Models, Answers and Liveboards are all TML objects; the model-optimization page's `default_date_bucket` is a TML property.
- **SQL appears nowhere in the server at all.** `grep -rni '\bsql\b' src test` over the whole MCP server returns **zero hits** — not in a tool description, not in a response schema, not in a payload. An external agent driving Spotter over MCP creates a session, sends a question, polls for updates, and receives an answer plus links. It never sees the statement that ran, and there is no tool that would return one.

> **Re-verified 2026-10-03 at `b038954`:** the same grep still returns zero hits after 37 changed files and two new tool versions. The newest tool, `get_data` (registry version `2026-10-02`), returns the rows of a saved Answer or Liveboard by GUID — it *"runs the object's saved question (its existing filters and columns, unchanged) against the current data"* — so the agent gains data access through a stored token query, not through a statement it can see or write.

> **Re-verified 2026-10-17 at `190b271`:** still zero hits. Registry version `2026-10-14` (now `latest`) adds `create_dashboard`, `modify_dashboard` and `get_dashboard_status`, built on the SpotterViz designer: the agent passes answers or written `instructions` and polls a `task_id`, and a Liveboard comes back. No statement crosses the boundary in either direction.

> **Re-verified 2026-11-06 at `6b1a399`:** still zero hits. `#227` lets `get_data` fetch the rows behind an unsaved Analytics Agent answer: the agent passes the `answer_id` from `get_session_updates` with `object_type` `ANALYTICS_AGENT_ANSWER`, and the server reads the answer's CSV export, *"Cells stay as the strings the export wrote."* The tool's description tells the agent to *"present the Agent's answer with the visualization it provides"* and to fetch the rows only to chart, reshape or combine them. The agent gains the result table of an answer it asked for, still not the statement that produced it.

> **Re-verified 2026-11-08 at `820bf16`:** still zero hits. `#230` routes `create_analysis_session` to the SpotterX conversation API when the instance runs SpotterX, and the session may now be opened on a Liveboard (`dashboard_id`) as well as a data source; with neither given and data-source discovery off, the call is refused and the agent is told to find one with `search_objects`. The agent still opens a conversation and reads its answers, never a statement.

> **Re-verified 2026-11-14 at `b419c76`:** still zero hits. `#234` rewords the `search_objects` tool description so the `query` field of a result is *"the saved question text for Answers/vizzes"* where it said *"Answer/viz sage tokens,"* and drops the product name from the first sentence. The field's own description (*"the sage/TML query tokens that define it"*) and the GraphQL comment quoted above are unchanged, so the artifact is the same token string; only the wording an agent reads first no longer names it.

> **Re-verified 2026-11-19 at `13750ba`:** still zero hits. `#236` post-processes the SpotterX event stream into the same simplified response format the server gave for Spotter 3, so an agent reading `get_session_updates` sees one shape on either backend; the stream carries the answer and its visualization, still not a statement.

> **Re-verified 2026-11-22 at `ee3fb86`:** still zero hits. `#243` moves the Liveboard from the SpotterX session to the message: `create_analysis_session` no longer takes `dashboard_id`, `send_session_message` does, and the agent is told to repeat it on follow-ups. `#245` makes an `answer_id` outlive the session ids it names (about eight hours) by carrying the conversation, so `get_data` and the dashboard tools reload an expired SpotterX answer *"from the recipe stored under its conversation"* — the stored artifact is again a recipe, not a statement.

> **Re-verified 2026-11-24 at `be4a754`:** still zero hits. `#249` adds a `question` update type to `get_session_updates`: when the Analytics Agent needs input before it can continue, the update carries the question `text`, suggested `options` (possibly empty), `multi_select` and `allow_free_text`, and the calling agent is told to show them to the user and send the answer back with `send_session_message`. The tool list did not change; what crosses the boundary gains a clarifying question, still not a statement.

> **Re-verified 2026-11-25 at `1005023`:** still zero hits. `#250` opens every SpotterX conversation with `gen_ui_summary: false` beside `enable_spotql: false`, because *"MCP Server does not support this at this time"*: the generative-UI summary is switched off for sessions an external agent opens. The tool list did not change; what crosses the boundary loses a rendering, not gains a statement.

> **Re-verified 2026-12-07 at `2b2911a`:** still zero hits. `#237` rewrites three tool descriptions so an outside agent stops hunting for a data source first: `create_analysis_session` now says *"You do not need to find a data source first: by default the Agent selects one automatically from the question"*, `data_source_id` is to be omitted by default and set only when the user named one or the call returned an error saying a data source is required, and `search_objects` and `get_data` are told not to be used to answer a new analytical question (*"Worksheets are not supported"* for `get_data`). The tool list did not change; the agent is steered toward handing the question to the Analytics Agent, which chooses the source, rather than to browsing the catalog itself.

> **Re-verified 2026-12-30 at `c321694`:** still zero hits. `#238` adds registry version `2026-12-28`: a `list_analysts` tool, and an `analyst_id` on `create_analysis_session`. An Analyst is *"a saved, purpose-built agent with its own instructions and data sources"*; a session opened on one stays on it for its whole life, cannot also take a `data_source_id`, and returns `analyst_not_found` or `analyst_forbidden` *"instead of falling back to the default agent."* Neither is offered on SpotterX. The server says an Analyst's upstream connectors *"are not accessible"* over MCP, *"so the answers can differ compared to using the Analyst directly,"* and tells the calling agent to pass what it knows through `additional_context`. What crosses the boundary is an agent's id, name and description, still not a statement.

> **Re-verified 2026-12-31 at `724bc57`:** still zero hits. `#289` makes an edited SpotterX answer reload as edited: the server now reads the agent session's artifacts and rebuilds the answer from the recipe of its latest version, where it used to rebuild the original, and it fails rather than fall back when an edited answer has no recipe. The `get_data` description tells the calling agent that *"the user can edit an answer after you receive it, and you are not told when they do"*, so it is to call again with the same `answer_id` when the user mentions a change. What is stored, versioned and reloaded is the recipe, still not a statement.

So the architectural claim on this page is stronger than it reads. It is not only that an LLM does not write the SQL — it is that **the SQL is not a product surface**. The token string is what gets stored, searched, shown and handed to other agents.

### The model itself becomes agent-authorable over MCP (added 2026-10-03)

Registry version `2026-10-01` (*"Spotter Model agentic model-creation tools added"*) gives an outside agent four tools that build a **new** model on a warehouse connection or **edit an existing** one: `create_model_session`, `send_model_message`, `get_model_updates`, `finalize_model`. An instruction (*"create a model for sales from the ORDERS and CUSTOMERS tables"*) goes to ThoughtSpot's own model builder, which drives the conversation and reports a Tables → Joins → Columns task list.

- **The human checkpoints are written into tool descriptions, addressed to the calling agent.** A proposed plan (a "Model Requirements Document", headed with sections such as `Metrics:` and `Dimensions:`) is *"a HARD STOP: show the plan to the user and WAIT for their explicit approval … NEVER auto-approve it"*; formulas need the user's sign-off before they are added; `finalize_model` saves only when called again with `confirm=true`.
- **The server says plainly what it cannot enforce.** On the connection: *"The server cannot tell a confirmed connection from an invented one, so it can only gate the case where none was given at all."* The plan is recognised by matching at least two heading regexes in the builder's streamed markdown, and `confirm` is a boolean the calling agent supplies.
- **An edit saves onto the model it opened.** `finalize_model` *"saves back to the same model without renaming it"*; no draft, branch or separate promotion step appears on the MCP surface.
- **The structural gate is a privilege.** The four tools are hidden from, and rejected for, a user without *"Can manage data"*.

## Practical Takeaways
- A major NL analytics vendor is publicly betting *against* free-form SQL generation, and marketing the bet as its differentiator.
- "Enforced, not assumed" is the crux: correctness is bought by removing the model's ability to choose the join, at the cost of only being able to answer what the model can express.
- Importing Snowflake/dbt semantic models rather than re-authoring them treats the semantic layer as a portable asset, not a product moat.
- Marketing-register documentation ("it is the architecture") should be read for the position it stakes, not for mechanism.

## Competitive read

⭐ **The most consequential document in this batch: a shipped, funded deterministic-composer architecture, marketed as the differentiator.** Seven vendor positions, each with the section that holds the other side; nothing about the other side is stated here.

(1) **The composer architecture, still alive.** ThoughtSpot generates the query deterministically from a governed model; the LLM resolves intent and a proprietary, database-specific engine emits the statement. The question this decides is what decides between a private query grammar and raw SQL: how many parties must read and write the grammar — the generating model, the agent adjudicating a failure, the customer's operator curating and debugging — and whether they can carry it; and, separately, whether the grammar's expressiveness ceiling (CTEs, multi-stage subqueries, `UNION ALL`, recursive windows, cross joins) has been passed. A competitor running the opposite architecture at scale is worth watching rather than dismissing, because no controlled head-to-head trial of the two exists. → `docs/spec/nl2sql_runtime.md`.

(2) **The guarantee and the freedom sit on two axes, not one.** "Enforced, not assumed" buys determinism by removing the model's freedom, and model capability rising until that freedom outweighs the guarantee is *one* axis. The second does not move with capability at all: who carries the grammar. ThoughtSpot carries its own — tokens are its product surface, its staff author the model, its engine consumes the tokens — so a burden argument against a private grammar does not transfer to it unchanged. Two falsifiable questions: **has the frontier moved past the composer's ceiling?** and **who pays to keep the grammar legible to everyone who must read a failure?** — on which ThoughtSpot's answer is that the vendor does. If ThoughtSpot later ships a raw-SQL escape hatch for the query shapes its engine cannot express, that is confirmation of the ceiling; if it does not and its accuracy holds, the ceiling may be domain-specific. A claim to re-check, not a settled score. → `docs/spec/nl2sql_runtime.md`.

(3) **Joins are the concrete face of the disagreement.** "Join logic … enforced, not assumed." The question: whether a join is enforced by the engine or offered as a hint — and whether an enforced join stays visible to the loop that must debug a wrong answer, since enforcement and debuggability trade against each other and ThoughtSpot's page does not say which side of that it lands on. → `docs/spec/semantic_layer.md`, `docs/spec/access_shaping.md`.

(4) **Importing external semantic models.** ThoughtSpot ingests Snowflake Semantic Views and dbt MetricFlow definitions — a model authored in another tool is imported rather than re-authored, so the semantic layer is treated as a portable asset. The question: whether business meaning may be authored by a foreign tool and imported as a whole, and what happens to a foreign payload's *physical* claims when the physical facts are owned elsewhere. `Q?: is there customer demand to import an existing dbt/Snowflake semantic model, and would a physical/semantic axis split survive a foreign payload whose physical claims must be ignored?` → `docs/spec/semantic_layer.md`.

(5) **Register warning for future readers.** This page is written in marketing register — "it is the architecture," "digital definition of the business itself." The architectural claim in (1) is specific enough to be load-bearing; almost nothing else here is. Mechanism must be taken from the sibling docs.

(6) **The SQL is not a product surface, and that is the sharpest form of the disagreement** (added 2026-08-21 from the MCP server repo — see Key Insights). ThoughtSpot's stored, searched and agent-facing query artifact is a **sage token string** like `'sales by region monthly'`; SQL appears nowhere in its MCP server. The question: what a person who cannot read SQL is handed to verify that the question was translated correctly — the artifact the query was generated *from*, or a decomposition of the statement that actually *ran*. Upstream is more readable; downstream is the only one that can be wrong in a way the reader can catch, because a token string cannot disclose a join the engine chose, a filter the model applied, or a value the system substituted. This also gives read (2)'s falsification condition a cheaper probe than watching for a raw-SQL escape hatch in the product: **watch whether an executed statement ever becomes visible on the MCP surface.** Today the tool catalog has no shape for one. → `docs/spec/query_breakdown.md`.

**Two limits on (6), stated so it is not over-read.** The MCP server is one distribution surface — the Spotter UI may expose more to a logged-in analyst than the tool schema does, and this read is evidence about the *agent-facing* surface only. And the token language is genuinely readable in a way raw SQL is not: `'sales by region monthly'` needs no decomposition step to be understood. The claim here is about what each artifact can be *checked* against, not about which reads more easily.

(7) **An outside agent may author the model the composer reads, and the checkpoints are requests to that agent** (added 2026-10-03 from the MCP repo — see *The model itself becomes agent-authorable*). Plan approval and the save confirmation are instructions in tool descriptions; what the server enforces is the data-modeling privilege, and an edit is saved onto the model that was opened. The question: when an outside agent edits the semantic layer, what stops a mistake reaching what other askers read — an instruction the client agent is asked to obey, or a structural boundary (a working copy, a promotion a person performs) that holds whatever the client does. → `docs/spec/mcp_server_forward.md`, `docs/research/competitors/COMPARISONS.md`.

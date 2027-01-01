# Alation Agent Builder and AIOS — evals before production, corrections routed to the layer

## Overview
- **Vendor**: Alation
- **Product**: Alation Agent Builder (announced 2025-10-01) / Alation Intelligence Operating System, AIOS (2026-07-14)
- **Subsystem**: agent-platform
- **Doc URL**: https://www.alation.com/aios/ — with https://www.alation.com/blog/introducing-aios-alation-intelligence-operating-system/, https://www.alation.com/news-and-press/alation-announces-agent-builder-delivering-enterprise-grade-ai-agents/ and https://www.alation.com/blog/ai-for-structured-data-production-ready-agents/
- **Captured at**: 2026-08-21
- **Topics**: AIOS, Agent Builder, Agent Studio, Knowledge Layer, evals, Q&A test sets, custom judges, self-improving loop, error routing, lineage, 120+ connectors, BYO model, Numbers Station

## Summary
**Two announcements, ten months apart, that describe one architecture — and it is the closest external match this directory has found to the agent-as-author loop cited at `docs/spec/agent_ops.md`.**

**Agent Builder (2025-10-01)** — *"A next-generation AI platform that gives enterprises the ability to deliver production-ready agents"* — ships named agents (**Query, Catalog Search, Deep Research, Dashboard**) grounded in the **Alation Knowledge Layer** (*"curated and governed data products"*). Three claims matter: *"Agents inherit fine-grained access controls from the Alation platform, ensuring compliance and trust"*; *"Built-in evaluations, Q&A test sets, and custom judges help achieve greater than 90% accuracy before deployment"*; and *"Enterprises can bring their own model to avoid vendor lock-in. Teams can use popular models like Claude, GPT, and Gemini, or bring their own."* 100+ data sources, deployed *"via MCP or REST API."*

**AIOS (2026-07-14)** wraps it as an operating system in layers — **Data** (*"The trusted record of what data you have and what it actually means"*), **Context**, **Agents**, with **Governance** as a wrapper (*"Policies enforced across every layer — not bolted on at the end"*) and **Self-improving** as a flywheel. Lineage is stated as *"Every figure traces back to its source, column by column, through every transformation"*; trust is *"scored automatically and surfaced at the moment of decision."* 120+ connectors; *"any model, any warehouse, any semantic layer, any storage"*; standards MCP, OpenLineage, OWL, RDF, SHACL, SCIM, SAML, OAuth, OAS. Agent Studio lets teams *"build agents that take action and prove they're acting correctly with evals before they ever reach production."* Pre-built agents are *"grounded in certified metadata from the start"*; custom agents — *"The logic, connectors, and prompts are yours to configure."* And the platform is explicitly agent-location-agnostic: *"It doesn't matter where you build your agents… Whether they run in Copilot, Snowflake, Gemini, a homegrown framework, or Alation's own Agent Studio."*

**The self-improving loop is the finding.** The AIOS post states the method as an operator procedure: *"run the agent, measure it against real business questions, diagnose each failure down to the metadata gap that caused it, correct the metadata, and test again"* — and the design goal as *"when something breaks, the error routes back to the layer that caused it, instead of surfacing as a wrong answer nobody can explain."*

The engineering write-up supplies the thesis underneath: *"Generating SQL from natural language is often considered the low-hanging fruit of enterprise AI—but turning that into a seamless, trustworthy, and production-ready experience is far more complex."* Naive generation fails because *"the query might use incorrect syntax, reference a non-existent table, or return no results at all. Worse, there's no feedback loop or awareness built into the process."* Their answer is agentic execution — *"an AI agent doesn't just predict a query, but actively executes it, checks for success, and adapts when issues arise"* — over a knowledge layer, because *"even when a generated SQL query executes successfully, that doesn't guarantee it's delivering the right answer,"* and *"for AI agents to operate responsibly and accurately, they must be grounded in a unified source of truth: a knowledge layer that encodes organizational definitions."* On semantics: *"These aren't just labels—they often map to precise SQL expressions and filters that, if misrepresented, lead to costly errors."*

## Snapshot context
Third of three Alation captures, and the only one drawn from launch material rather than documentation — flagged as such, because this directory's convention keeps vendor thought-leadership in the research categories. It is held here anyway because these two announcements are the **only statement of the platform's operating model**, and the technical documents ([Aggregated Context API](260821_aggregated_context_api.md), [AI Agent SDK](260821_ai_agent_sdk.md)) describe components without describing the loop they sit in. Read the quotes as vendor claims about shipped product, and check anything load-bearing against the docs.

The architecture traces to **Numbers Station**, acquired 2025-05-20 — an 18-person Stanford-origin team with $17.5M Series A from Madrona, whose 2024 argument the archive already holds at [nl2sql/240226](../../nl2sql/240226_blog_numbers_station_key_making_text_to_sql_work.md). That entry recorded Numbers Station concluding, after building text-to-SQL for large data teams, that *the paradigm itself is fundamentally limited*. **Agent Builder is what that conclusion became once it had a catalog underneath it** — which makes the 240226 entry a live provenance document rather than a dated vendor blog.

## Key Insights

### The loop is the product, and it is stated as an operator procedure
Run → measure against real business questions → diagnose to the metadata gap → correct the metadata → test again. Nothing about that sentence is novel; what is notable is a vendor **selling it as the deliverable** rather than selling generation accuracy. It concedes that the agent will be wrong and makes the recovery path the thing you buy.

### "Corrections route to the right layer" is the sharpest idea in the capture
The claim is that a failure is attributed to **data, context, or agent**, and the fix is applied there — so *"fixes improve every agent that touches that context, not just one output."* This is a real architectural commitment: it requires the failure to be diagnosable to a layer, which is only possible if the layers are separable and the trace records which one supplied what.

### Evals before production, with custom judges
*">90% accuracy before deployment"* via built-in evaluations, Q&A test sets and custom judges. The number is an outcome customers reach on their own data, not a benchmark of the product — which is the right shape of claim for an enterprise buyer and the wrong shape for a comparison against a leaderboard standing (`docs/research/AGENTS.md` (Benchmark Anchor)). **Do not put them side by side; they measure different things.**

### Governance as a wrapper, not a layer
*"Policies enforced across every layer — not bolted on at the end."* Combined with ACL inheritance from the catalog, Alation's position is the same as Denodo's: the agent is a consumer of an enforcement point that already exists.

### Agent-location-agnostic is a distribution strategy
*"Whether they run in Copilot, Snowflake, Gemini, a homegrown framework, or Alation's own Agent Studio"* — Alation is content to be the context substrate under Microsoft's, Snowflake's or Google's agent, and to sell its own where it can. A vendor that wins either way is harder to displace than one that must win the agent.

## Practical Takeaways
- Selling the correction loop instead of the accuracy number is a defensible enterprise posture. It survives the first wrong answer, which an accuracy claim does not.
- "Diagnose each failure down to the metadata gap that caused it" is only implementable if traces record provenance per layer. That is a logging requirement before it is an AI one.
- When a competitor is happy to run under someone else's agent, the competitive question stops being "whose agent is better" and becomes "whose context does the agent use."

## Related Posts
- [Aggregated Context API](260821_aggregated_context_api.md)
- [AI Agent SDK](260821_ai_agent_sdk.md)

## Competitive read

**(1) ⭐ Alation's loop is agent-as-author over the same catalog the answering agent reads, driven by observed failure rather than by mining.** Snowflake Autopilot mines query history into semantic models — automation of authoring. Alation's loop is *diagnose the failure to the metadata gap, correct the metadata, and every agent touching that context improves* — the same dual contract, on a different axis. The two mechanisms (history-mining vs. failure-attribution) should be distinguished wherever external equivalents are named. `Q?: which external vendor is the closest equivalent to an agent that edits the catalog the answering agent reads — and is the equivalence on the history-mining axis or the failure-attribution axis?` → `docs/research/competitors/COMPARISONS.md`, `docs/spec/agent_ops.md`, `docs/spec/suggestion.md`.

**(2) ⭐ A pre-deployment correctness gate ships — evals, Q&A test sets and custom judges — and it is an automated one.** This directory's strongest surviving observation had been that competitors stop short of gating *what may be called true* — Wren's paid tier gates visibility not correctness, Snowflake's `verified_by` is honour-system free text. Alation's gate is a correctness gate. What it is *not* is an **adjudication** gate: the judge is automated, the threshold is a number, and nothing captured shows a human registering a specific answer as true, one item at a time. The question: who adjudicates what may be called true — an automated judge against a threshold, or an operator, one item at a time. The old phrasing "they do not gate at all" will not survive contact with a customer who has read Alation's material. → `docs/spec/sql_eval.md`, `docs/spec/column_label_gate.md`.

**(3) Execution success is explicitly not correctness.** *"Even when a generated SQL query executes successfully, that doesn't guarantee it's delivering the right answer"* — stated by a vendor with a completely different lineage. The question: whether a run is judged on execution success or on result correctness, and which kinds of non-answer are distinguished when the loop stops. → `docs/spec/sql_eval.md`, `docs/spec/nl2sql_runtime.md`.

**(4) The semantics live in an expression library over curated products.** Alation's Knowledge Layer is *"curated and governed data products"* and its semantics *"map to precise SQL expressions and filters."* Nothing captured says whether Alation binds a **query role** to those fields, so it cannot yet be placed on the metric/dimension axis. The question: what the durable unit of business meaning is, and whether a declared role constrains which clause a field may occupy. → `docs/spec/semantic_layer.md`. _DEFER on the role axis — one-line cause: the launch material describes semantics as SQL-expression mappings without stating whether a role constrains which clause a field may occupy._

**(5) A read that is *not* available here, and saying so is the point.** Nothing in the Alation material addresses value linking — the question→data-values gap — at all: not as a solved problem, not as an open one. That is an **absence, and by this directory's own rule an absence is evidence about the surface, not the company.** Check it before using it. The question: how a literal in the question is resolved to a value in the data. → `docs/spec/code_mapping.md`.

# Denodo GenAI — where governance lives, and where the SDK runs

## Overview
- **Vendor**: Denodo
- **Product**: Denodo Platform 9.5 / Denodo AI SDK / Data Marketplace
- **Subsystem**: governance-and-deployment
- **Doc URL**: https://community.denodo.com/kb/en/view/document/Denodo%20GenAI%20Frequently%20Asked%20Questions — with https://www.denodo.com/en/press-release/2026-07-16/denodo-platform-95-provides-agentic-ai-active-context-act-effectively-and-responsibly and https://www.denodo.com/en/document/solution-brief/denodo-active-context-layer-agentic-ai
- **Captured at**: 2026-08-21
- **Topics**: Active Context Layer, policy enforcement, MCP, on-prem deployment, container deployment, vectorization, Data Marketplace tagging, metric views, enterprise knowledge graph, query review, Platform 9.5

## Summary
**The governance sentence is the one to keep**, because it states a design position rather than a feature: *"The same access controls and policies are enforced across all consuming applications accessing data via Denodo Platform, and this includes AI Applications accessing data via AI SDK APIs or MCP interactions."* Denodo's claim is that the agent is **not a new policy surface at all** — it is one more consumer of a policy layer that already existed for BI tools and applications, and the agent inherits it by construction because every query it can produce runs through the same engine.

Three further facts from the same FAQ:

- **Deployment**: the SDK *"can be deployed on-prem, in the cloud, or in a container based deployment."* Model choice is the customer's — *"The client holds the sole responsibility for selecting its LLM."*
- **Curation surface**: *"tagged views can then be vectorized after synchronizing the Denodo Data Marketplace with a vector database through AI SDK endpoints."* View tagging in the Marketplace is what decides the agent's retrieval corpus.
- **Transparency**: *"Users are able to review the context, which includes the views considered for the query and review the query which has been used for execution."* Both the candidate set and the executed query are exposed to the end user.

**Platform 9.5 (released 2026-07-16)** wraps this as the *"Active Context Layer"* — a *"truly federated Active Context Layer for Agentic AI that unifies semantics, governance, provenance, and live enterprise access across the organization"*, with the positioning line: *"Instead of forcing organizations to centralize everything into one platform, the Denodo Platform enables AI agents to securely access trusted context across hybrid, multi-cloud, SaaS, and on-premises environments."* The release adds **metric views** — *"consistent, standardized metrics within the semantic layer"* — an *"expanded enterprise knowledge graph"*, Denodo Assistant with *"enhanced reasoning and disambiguation capabilities"*, and integrations for Databricks, Azure AI Search and vector search.

## Snapshot context
Third of three Denodo captures, taken to settle deployment and governance before any read leans on them — the failure mode [the Wren open-core correction](../wrenai/260820_open_core_boundary.md) established, where a capability's absence in the free surface was mistaken for the company's position. Denodo is not open core in the same sense (the SDK is open source; the Platform is licensed), but the same discipline applies: check what is packaged where before arguing.

## Key Insights

### Policy inheritance is the architectural claim, and it is a consequence of the composer
Because the agent emits VQL and VQL runs on Denodo's engine, there is **no path by which the agent can produce a query that escapes the policy layer**. This is not a governance feature bolted onto an agent; it is what you get for free once the agent cannot address the underlying source directly. It is the strongest argument the composer camp has, and Denodo is the cleanest instance of it in this directory — stronger than ThoughtSpot's, because Denodo's policy layer predates the agent by two decades and already governs non-AI consumers.

### "Federated context" is a positioning line aimed at the warehouse vendors
*"Instead of forcing organizations to centralize everything into one platform"* is aimed squarely at Snowflake and Databricks. Note it is the **same argument Wren AI's blog makes** — *"the era of the Great Centralization is officially dead"*, Ephemeral Joins over Permanent Pipelines — but Denodo makes it from a product that has done exactly this since long before LLMs, and [the Wren capture found the product did not back the argument](../wrenai/260819_stack_position.md) (one project binds one `data_source`). **Denodo arrived at the argument and has the artifact.** That is a third position on an axis where this directory previously had two.

### Metric views arrive in 9.5, which is a movement on the split
Denodo did not have a metric abstraction in the semantic layer; 9.5 adds one, framed as *"consistent, standardized metrics within the semantic layer."* What the retrieved material does not say is whether a metric view **binds** what may appear in a `GROUP BY` the way Cube's measures do, or merely offers a curated view. That distinction is the whole of `docs/spec/semantic_layer.md`, so it is the next thing to check on this vendor.

> **Answered 2026-10-03, from the AI SDK's own rules for metric views** (`api/prompts/vql_rules/metric_vql.py` @ `public_v1_4`, rewritten in 1.4 *"for newer Denodo Platform behavior, including HAVING filters on metrics and a rule that metric views cannot be joined with other views"*). A metric field is reachable only through a function: *"Project metrics with EVALUATE_METRIC("metric_field")… Do not project a metric directly as a normal field"*; *"Do not include EVALUATE_METRIC(...) expressions in the GROUP BY clause"*; *"You cannot apply filters on metric fields in the WHERE clause"* — only in `HAVING`; *"NEVER apply aggregation functions to dimension fields"*; and *"Metric views cannot be JOINed with other views."* So a metric view **binds the clause a field may occupy**, Cube-style, rather than offering a curated view. One caveat on provenance: this is the vendor's SDK describing its platform to its own model, not the Platform 9.5 reference; the release note ties the rules to platform behavior, which is why it is read as binding.

> **Tightened 2026-11-21, at `public_v1_5`** (release note: *"Tightened metric view VQL rules so metrics are projected only with EVALUATE_METRIC and further calculations are applied in an outer query"*). The rules now open on *"aggregations and metric calculations are pre-defined. This means that you can only project dimensions and calculate metrics using the EVALUATE_METRIC function,"* and add: *"To perform any other manipulation on top of an EVALUATE_METRIC expression, you must first project"* it in a subquery, with arithmetic such as `ROUND("total" / 40.0, 1)` applied in the outer query. *"NEVER apply aggregation functions to dimension fields"* now ends *"…and they will be done via EVALUATE_METRIC(...)."* The GROUP BY, WHERE/HAVING and no-join rules are unchanged.

### Curation is tag-then-vectorize, and it is human-gated by default
The retrieval corpus is not "everything in the catalog" — it is **tagged views synced from the Data Marketplace**. That is an explicit human curation step upstream of the agent, rather than a catalog that indexes whatever exists. → `docs/spec/semantic_layer_retrieval.md`.

## Practical Takeaways
- When a vendor's agent cannot address the source directly, its governance story is free and complete. When the agent writes native SQL, governance must be built at the seam — and must be argued for.
- "Deployable on-prem, in cloud, or in a container" plus a documented local-model path removes deployment from the competitive comparison. Check it before claiming it.
- The Marketplace-tagging step is the equivalent question to ask any catalog-grounded competitor: **who decides what the agent can see, and is it a person?**

## Related Posts
- [AI SDK — text-to-VQL over the virtualization layer](260821_ai_sdk_text_to_vql.md)
- [AI SDK Evaluator and the published benchmark](260821_ai_sdk_evaluator_benchmark.md)

## Competitive read

**(1) ⭐ Policy is enforced inside Denodo, for every consumer, and the agent gets it by inheritance.** This is the same position [the Wren commercial capture](../wrenai/260820_commercial_agentic_mode.md) recorded (Wren enforces policy inside Wren Engine) — but Denodo makes it far more strongly, because its policy layer is the incumbent one in the customer's estate and already governs their Tableau and their applications. **In a Denodo account, "permissions are externalized to your gateway" is not obviously the better story**: the customer already has a working, audited enforcement point, and an agent product that keeps permission values and judgment outside itself is asking them to route around it. Worth a sales-side answer, not just an architectural one. The question: where permission values and judgment live — inside the product, or in a customer-side gateway that rewrites, authenticates and executes — and what the in-product half shapes. → `docs/spec/proxy.md`, `docs/spec/access_shaping.md`.

**(2) Curated, not indexed.** Tag views in the Marketplace, then vectorize — a human decides the agent's corpus, arrived at by a vendor with no air-gap constraint. It also means Denodo treats "the catalog" and "what the agent sees" as different sets. The question: who decides what the agent can see, and whether it is a person. → `docs/spec/semantic_layer_retrieval.md`.

**(3) Transparency stops at showing the candidate set and the executed statement.** Denodo exposes *"the views considered for the query"* and the query itself — candidate set plus final artifact. Showing a query is not explaining it, and a VQL statement shown to a business user is *less* legible than SQL, not more. The question: whether the trust surface is the statement or a deterministic decomposition of it. → `docs/spec/query_breakdown.md`.

**(4) Metric views bind the query role, through syntax rather than declaration alone** (DEFER closed 2026-10-03 — see *Metric views arrive in 9.5*). A metric is projected only as `EVALUATE_METRIC("metric_field")`, never grouped, filtered only in `HAVING`, computed on further only from an outer query (since 1.5), and a metric view joins nothing. The question it decides: whether a vendor that owns its runtime binds a declared role once it adds a metric abstraction — Denodo did, in the release that added one. → `docs/spec/semantic_layer.md`.

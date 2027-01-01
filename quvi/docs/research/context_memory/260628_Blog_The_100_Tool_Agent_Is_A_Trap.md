# The 100-Tool Agent Is a Trap

**Source** Prosodica (AI Engineer talk) · 2026-06-28 · [original](https://www.youtube.com/watch?v=vh2VGuQ3zhY) · Sohail Shaikh & Ankush Rastogi (Prosodica — data scientist / senior data solutions engineer; talk at AI Engineer conference, "AI Engineer" channel)
**Difficulty** L3 · **Verdict** KEEP

## Summary
- The **"fat agent"** antipattern — loading every tool definition into every request — collapses on accuracy, token cost and latency as the catalog grows.
- Measured: a fat agent falls from ~78% correct tool choice at 10 tools to ~13% at ~1,000, while a **semantic router holds above 83%** across all catalog sizes.
- The fix is explicitly "RAG for tools": embed tool descriptions offline, retrieve top-K at runtime, and inject only those schemas.

## Progression
This talk is the production-benchmark articulation of the collection's tool-context-management cluster, resting on two predecessors. It is the practitioner-facing complement to [「Outcome-Aware Tool Selection for Semantic Routers: Latency-Cost-Aware Tool Selection」](../agent_engineering/260313_Outcome_Aware_Tool_Selection_For_Semantic_Routers.md), which tackles the *same* semantic-router-for-tools mechanism from the research side — improving the router's own accuracy (OATS interpolates tool embeddings toward the centroids of queries they succeeded on, raising NDCG@5 on MetaTool/ToolBench) — where this talk supplies the end-to-end accuracy/latency/cost case for adopting the router at all. Its headline external evidence is [「Code execution with MCP: Building more efficient agents」](../agent_engineering/251104_blog_anthropic_code_execution_with_mcp.md), the Anthropic write-up whose 150K→2K (98.7%) figure the speakers cite as the signal that large tool catalogs must be retrieved on demand, not dumped — though that write-up reaches the goal by a *different* route (the agent writes code against MCP servers) than this talk's retrieval-and-inject router.

- **next** [Building monday.com Sidekick: why capable agents need more than just tools](../agent_engineering/260811_Blog_Building_Monday_Com_Sidekick_Why_Capable_Agents_Need_More_Than_Just_Tools.md) · 260811 — the same more-tools-reverses-capability claim, with the benchmark this post lacks
- **rival** [The expanding toolkit](../agent_engineering/260508_Blog_The_Expanding_Toolkit.md) · 260508 — measured contrary case for pre-filtering: ~78%→~13% selection accuracy over 10→~1000 tools, prescribing an embedding router
- **empirical_backup** [Code execution with MCP: Building more efficient agents](../agent_engineering/251104_blog_anthropic_code_execution_with_mcp.md) · 251104
- **peer** [Outcome-Aware Tool Selection for Semantic Routers: Latency-Constrained Learning Without LLM Inference](../agent_engineering/260313_Outcome_Aware_Tool_Selection_For_Semantic_Routers.md) · 260313 · [Stop AI Agent Hallucinations: 5 Techniques + Production Patterns — Elizabeth Fuentes, AWS](../agent_engineering/260711_Blog_Stop_AI_Agent_Hallucinations_5_Techniques_Production_Patterns.md) · 260711
- **theoretical_motivation** [How Stripe Built their Knowledge AI Platform: A Company-Wide AI Agent on Deep Agents, Live in 1 Week](../agent_engineering/260803_Blog_How_Stripe_Built_Their_Knowledge_AI_Platform_Company_Wide_AI_Agent_On_Deep_Agents.md) · 260803

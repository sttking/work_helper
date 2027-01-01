# Model for the token, not the table

**Source** dbt Labs · 2026-08-17 · [original](https://www.getdbt.com/blog/model-for-the-token-not-the-table) · Britton Stamper (dbt Labs)
**Difficulty** L2 · **Verdict** KEEP

## Summary
- Querying Gong through an MCP wrapper cost **8,300 tokens per transcript** — about **240,000 tokens** for one account's ~30-call history in context.
- The fix is an **incremental dbt job invoking warehouse-native AI functions** to compress transcripts into structured summaries at batch pricing before any agent sees them.
- Compression is **20× or more** (10,000+ tokens → a few hundred), summaries are **74× fewer tokens** and "99% cheaper to serve," at low tens of dollars per 1,000 calls.

## Progression
This attaches to the semantic-layer-as-LLM-grounding line as dbt Labs' fifth installment. Its nearest priors — 「The dbt MCP Server Comes to Claude: Governed Context One Sign-In Away」, [Deliver reliable AI with the dbt Semantic Layer and dbt MCP Server](260205_blog_dbt_semantic_layer_mcp_server_reliable_ai.md), and [Modernizing the Semantic Layer Spec](260121_Blog_Modernizing_The_Semantic_Layer_Spec.md) — are delivery, authoring and thesis-restatement installments.

Unlike those, this one carries a claim-level delta: **the modeled layer is extended from structured metrics to *unstructured* source data, with token cost per question as the modeling objective function**, backed by first-party compression and cost figures. So it is not the capped same-organization repetition. But the same claim already exists one domain over, in a dense pre-compression cluster — 「Cross-Lingual Token Arbitrage (260602)」, [LocalSplitter](../context_memory/260414_LocalSplitter_Reducing_Cloud_LLM_Token_Usage_Coding_Agent.md) — which makes this a domain-transfer extension across two dense neighbourhoods, so CORE is demoted to KEEP. It does function as a bridge from the ontology modeling line to context-memory token economics, which is why it is not demoted further.

- **peer** [Deliver reliable AI with the dbt Semantic Layer and dbt MCP Server](260205_blog_dbt_semantic_layer_mcp_server_reliable_ai.md) · 260205

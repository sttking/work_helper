# Introducing Cursor Router

**Source** Cursor · 2026-07-22 · [original](https://cursor.com/blog/router) · Cursor Team (Cursor)
**Difficulty** L2 · **Verdict** KEEP

## Summary
- Cursor Router classifies each request and picks a model, trained on 600k+ live requests and validated by online A/B tests across millions of production requests.
- Its substance is measurement discipline: the classifier is supervised on user satisfaction (AFC) rather than benchmark labels, and trained on data where routing itself causes cache misses.
- So the reported savings are net of switching cost — 30–50% at three high-volume enterprise accounts with no quality decrease, and 60% in A/B at frontier-level quality.

## Progression
This is the **production** installment of the INF-Route line. [「RouteLLM: Learning to Route LLMs with Preference Data」](240626_RouteLLM_Learning_To_Route_LLMs_Preference_Data.md) established learned routing from *preference labels* — but it learns from offline signals. Cursor Router replaces that supervision entirely with **live user-satisfaction telemetry (AFC, code keep-rate)** over 600k+ requests, and — the part no prior member does — **trains and evaluates with routing-induced cache misses inside the cost accounting**, so its savings are net of switching cost. Same-org lineage: [「Making Fable Cheaper Than Opus」](260713_Blog_Making_Fable_Cheaper_Than_Opus.md) is the cost-framing predecessor this productizes.

- **prev** [RouteLLM: Learning to Route LLMs with Preference Data](240626_RouteLLM_Learning_To_Route_LLMs_Preference_Data.md) · 240626
- **prev** [Making Fable Cheaper Than Opus](260713_Blog_Making_Fable_Cheaper_Than_Opus.md) · 260713
- **next** [How Cursor Router chooses the right model for the task](260806_Blog_How_Cursor_Router_Chooses_The_Right_Model_For_The_Task.md) · 260806 — installment 2: the routing policy the launch post explicitly withheld
- **next** [Introducing the Databricks AI Index: The state of enterprise AI tokenomics](261116_Blog_Introducing_The_Databricks_AI_Index_The_State_Of_Enterprise_AI_Tokenomics.md) · 261116 — cost per unit of completed work rather than per token, now as gateway telemetry across 10k+ firms: provider switching, open-weight share and per-user spend concentration
- **peer** 「Agentic Routing: The Harness-Native Data Flywheel」 · 260713 · [How Cortex AI Function Studio can help improve quality while reducing AI inference costs](260721_Blog_How_Cortex_AI_Function_Studio_Can_Help_Improve_Quality_While_Reducing_AI_Inference_Costs.md) · 260721
- **see also** [Cache-Aware Prompt Compression: A Two-Tier Cost Model for LLM API Caching](../context_memory/260717_Paper_Cache_Aware_Prompt_Compression_Two_Tier_Cost_Model_For_LLM_API_Caching.md) · 260717

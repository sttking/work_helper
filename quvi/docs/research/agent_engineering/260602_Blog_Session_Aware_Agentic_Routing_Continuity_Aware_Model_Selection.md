# Session-Aware Agentic Routing: Continuity-Aware Model Selection for Long-Horizon LLM Agents

**Source** vLLM · 2026-06-02 · [original](https://vllm.ai/blog/2026-06-02-session-aware-agentic-routing) · Xunzhuo Liu, Bowei He, Huamin Chen, Haichen Zhang, Andy Luo (AMD) and the vLLM Semantic Router Team
**Difficulty** L3 · **Verdict** CORE

## Summary

- Session-Aware Agentic Routing adds session-level continuity to the vLLM Semantic Router, on the thesis that "sometimes the router must not switch".
- Re-deciding every message breaks three things — tool results leaving the issuing model, non-portable provider state, a discarded prefix cache — so SAAR separates hard locks from reset boundaries.
- Over 21,600 deterministic turns it cut switches 79.29%, eliminated all 3,836 unsafe switches and saved an estimated 78.71%, with 0 continuity violations across 2,896 live AMD ROCm requests.

## Progression
The inference collection already has a thick **LLM routing/model-selection lineage**. Its routers optimize "which model is cost-optimal" per turn along a cost·budget axis. SAAR layers a **"is it OK to switch right now" continuity gate** on top of such a policy, blocking the cases where a cost-optimal choice breaks session consistency — an item that moves the routing discussion from a single request to the multi-turn session unit. Also, the prefix cache that is central to switch cost is a direct extension of the vLLM automatic prefix caching covered in [「How Prompt Caching Works: Paged Attention and Automatic Prefix Caching」(251130)](../context_memory/251130_How_Prompt_Caching_Works.md) — SAAR's "switch economics" explicitly prices that prefix-cache checkout cost.

- **prev** [KV-Cache Aware Prompt Engineering: How Stable Prefixes Unlock 65% Latency Improvements](../context_memory/250818_KV_Cache_Aware_Prompt_Engineering.md) · 250818
- **next** SAAR -> Themis algorithm layer
- **next** SAAR continuity-aware→Fusion multi-model decision
- **next** [Making Fable Cheaper Than Opus](260713_Blog_Making_Fable_Cheaper_Than_Opus.md) · 260713 — session-level routing continuity; this locates cost in lead trajectory length rather than model selection
- **see also** [How Prompt Caching Works: Paged Attention and Automatic Prefix Caching](../context_memory/251130_How_Prompt_Caching_Works.md) · 251130 · [Beyond a Single Model: Building Mixture-of-Models Systems with vLLM Semantic Router](260721_Blog_Beyond_A_Single_Model_Building_Mixture_Of_Models_Systems_With_Vllm_Semantic_Router.md) · 260721

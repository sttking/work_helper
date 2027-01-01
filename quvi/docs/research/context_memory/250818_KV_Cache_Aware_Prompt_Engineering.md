# KV-Cache Aware Prompt Engineering: How Stable Prefixes Unlock 65% Latency Improvements

**Source** F5 (Ankit Sinha) · 2025-08-18 · [original](https://ankitbko.github.io/blog/2025/08/prompt-engineering-kv-cache/) · Ankit Sinha (F5)
**Difficulty** L3 · **Verdict** CORE

## Summary
A post that systematically experiments with how a stable prompt prefix affects KV cache hit rate. On the SCBench dataset, it compares a group that keeps the system prompt fixed (85.2% cache hit) against a group that perturbs it slightly each time (0% cache hit), deriving a 65% reduction in median TTFT, a 71.3% cost reduction, and $237,500 in annual savings at 10,000 requests/day. The core message is that this is "an optimization achievable through prompt design alone, with no infrastructure changes."

## Progression
If «Prompt Cache: Modular Attention Reuse for Low-Latency Inference» made attention-state reuse an *infrastructure* capability by precomputing and reusing recurring prompt modules **position-independently** (explicitly going beyond the prefix-only reuse of vLLM/SGLang), and [«Context Engineering for AI Agents (Manus)»](250718_Context_Engineering_Manus.md) declared that "KV-cache hit rate is the single most important metric for a production agent," then this post provides the practical bridge between the two — moving the lever from the serving engine to the *prompt author*, and quantitatively validating how prompts should be designed to raise cache hits, using an Azure OpenAI GPT-4.1-mini benchmark.

- **prev** [Context Engineering for AI Agents: Lessons from Building Manus](250718_Context_Engineering_Manus.md) · 250718
- **next** [How Prompt Caching Works: Paged Attention and Automatic Prefix Caching](251130_How_Prompt_Caching_Works.md) · 251130
- **next** [Session-Aware Agentic Routing: Continuity-Aware Model Selection for Long-Horizon LLM Agents](../agent_engineering/260602_Blog_Session_Aware_Agentic_Routing_Continuity_Aware_Model_Selection.md) · 260602
- **next** [Cache-Aware Prompt Compression: A Two-Tier Cost Model for LLM API Caching](260717_Paper_Cache_Aware_Prompt_Compression_Two_Tier_Cost_Model_For_LLM_API_Caching.md) · 260717 — measures the cache (two-tier, ~3500-token threshold, rho 0.83), turning a design principle into a parameterized cost model

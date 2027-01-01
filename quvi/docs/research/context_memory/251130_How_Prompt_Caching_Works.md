# How Prompt Caching Works — Paged Attention and Automatic Prefix Caching Plus Practical Tips

**Source** Sankalp · 2025-11-30 · [original](https://sankalp.bearblog.dev/how-prompt-caching-works/) · Sankalp
**Difficulty** L3 · **Verdict** CORE
- **Source access**: the live URL returns HTTP 403 behind a Cloudflare challenge; readable via the Wayback capture of 2026-05-06.

## Summary
A technical post that dissects vLLM's prefix caching internals at the PagedAttention level. It explains in detail the structure where SHA-256 parent-hash chaining is performed in 16-token block units to achieve O(1) block matching, and `find_longest_cache_hit()` sequentially walks the block hashes and reuses every block up to the first miss point. If the hash of block N matches, all of blocks 0~N-1 are guaranteed identical, so verifying the entire prefix is completed in a single hash lookup.

## Progression
Where [«KV-Cache Aware Prompt Engineering»](250818_KV_Cache_Aware_Prompt_Engineering.md) provided an application-side guide to raising cache hit rate through prompt design, this post dissects the engine-internal mechanism beneath it — explaining how vLLM implements prefix caching (block hash computation, parent chaining, find_longest_cache_hit), why only the prefix is cached (causal attention), and what implications this understanding gives for practical prompt design. On the INF-PromptCache thread it is the mechanism layer: the block-hash matching described here is exactly what makes cache-aware sticky routing (route a same-prefix request to the node already holding the blocks) worthwhile, and what the infrastructure/storage-tiering attack on cache hit rate ultimately rests on.

- **prev** [KV-Cache Aware Prompt Engineering: How Stable Prefixes Unlock 65% Latency Improvements](250818_KV_Cache_Aware_Prompt_Engineering.md) · 250818
- **next** [The math behind how LLMs are trained and served – Reiner Pope](../agent_engineering/260429_blog_dwarkesh_reiner_pope_math_llm_training_serving.md) · 260429
- **see also** [Session-Aware Agentic Routing: Continuity-Aware Model Selection for Long-Horizon LLM Agents](../agent_engineering/260602_Blog_Session_Aware_Agentic_Routing_Continuity_Aware_Model_Selection.md) · 260602 · [Getting more from each token: How Copilot improves context handling and model routing](../agent_engineering/260617_Blog_Getting_More_From_Each_Token_How_Copilot_Improves_Context_Handling_And_Model_Routing.md) · 260617

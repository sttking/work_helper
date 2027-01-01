# How GPT, Claude, and Gemini are actually trained and served – Reiner Pope

**Source** Dwarkesh Patel · 2026-04-29 · [original](https://www.youtube.com/watch?v=xmkSf5IS-zw) · Dwarkesh Patel × Reiner Pope (CEO, MatX; ex-Google TPU)
**Difficulty** L4 · **Verdict** CORE

## Summary
- Pope reconstructs frontier-lab serving and training choices from a handful of API prices and two roofline terms, where one step costs max(memory time, compute time) and nothing else.
- Optimal batch lands near 300 × sparsity regardless of model size, and expert parallelism inside one rack carries inference because pipeline parallelism splits weights but never the KV cache.
- Price leaks architecture: Gemini 3.1's 50% surcharge above 200k tokens marks the memory-compute crossover, and equalizing training/RL/inference cost implies ~100× over-training vs Chinchilla.

## Progression
This post is a lecture that synthesizes inference economics at the first-principles level, consolidating several progressions within the category in one place. If 「Scaling Large MoE Models with Wide Expert Parallelism on NVL72 Rack Scale Systems」 presented the throughput gains of MoE Wide-EP at NVL72 rack scale from NVIDIA's perspective, this lecture derives the same conclusion via roofline analysis and the dimensionless constant `300 × sparsity`. If 「Think Smart and Ask an Encyclopedia-Sized Question: Multi-Million Token Real-Time Inference for 32X More Users」 and 「How to Reduce KV Cache Bottlenecks with NVIDIA Dynamo」 were cases of engineering around the long-context memory bandwidth bottleneck, this lecture explains why that bottleneck itself keeps the frontier labs stalled at 100K~200K context. If 「Prompt Caching — Anthropic API Documentation」 and [「How Prompt Caching Works: Paged Attention and Automatic Prefix Caching」](../context_memory/251130_How_Prompt_Caching_Works.md) covered the operation and operations of the prompt cache, this lecture reverse-engineers from price how much of a cache price difference sits in which memory tier (HBM/DDR/flash/spinning disk). If 「System Design for Next-Gen Frontier Models」 covered next-generation model system design from SemiAnalysis's perspective, this lecture draws out, in chalk, the mathematical lower bounds of that design.

- **prev** [How Prompt Caching Works: Paged Attention and Automatic Prefix Caching](../context_memory/251130_How_Prompt_Caching_Works.md) · 251130
- **next** [Chip design from the bottom up – Reiner Pope](../foundations/260522_Blog_Chip_Design_From_The_Bottom_Up_Reiner_Pope.md) · 260522 — The immediately preceding piece in the same Reiner Pope x Dwarkesh series — datacenter cost (roofline) → one layer below, gate-level chip assembly

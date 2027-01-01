# Learning When to Attend: Conditional Memory Access for Long-Context LLMs

**Source** arXiv · 2026-03-18 · [original](https://arxiv.org/abs/2603.17484) · Sakshi Choudhary, Aditya Chattopadhyay, Luca Zancato, Elvis Nunez, Matthew Trager, Wei Xia, Stefano Soatto
**Difficulty** L3 · **Verdict** CORE

## Abstract
Addresses the problem that language models struggle to process context beyond their training length. L2A (Learning To Attend) learns, per token, whether to invoke global attention or rely on local context alone, enabling conditional long-range memory access. On Qwen models, while extending context from 32K to 128K tokens, it skips global attention on about 80% of tokens yet maintains performance within 3% of standard training. A custom GPU kernel achieves up to roughly 2x improvement in training throughput and TTFT, and post-training pruning reduces KV cache memory by up to 50%.

## Progression
- **next** [Stateful Reasoning via Insight Replay](260514_Paper_Stateful_Reasoning_Via_Insight_Replay.md) · 260514
- **next** [PEEK: Context Map as an Orientation Cache for Long-Context LLM Agents](260520_Paper_PEEK_Context_Map_Orientation_Cache_Long_Context_LLM_Agents.md) · 260520
- **rival** [Learning how to Forget: Fine-tuning for Long-Context Sparse Attention](260820_Paper_Learning_How_To_Forget_Fine_Tuning_For_Long_Context_Sparse_Attention.md) · 260820 — learns the routing policy vs. holds the policy fixed and adapts the weights to it

# ReContext: Recursive Evidence Replay as LLM Harness for Long-Context Reasoning

**Source** arXiv preprint · 2026-07-02 · [original](https://arxiv.org/abs/2607.02509) · Yanjun Zhao, Ruizhong Qiu, Tianxin Wei, Yuanchen Bei, Zhining Liu, Lingjie Chen, Ismini Lourentzou, Hanghang Tong, Jingrui He (affiliations not listed on the arXiv page)
**Difficulty** L3 · **Verdict** KEEP
- **Code**: https://github.com/Yanjun-Zhao/ReContext (released by the authors)

## Abstract
Long-context LLMs increasingly *have* the relevant evidence in the window but fail to *use* it — a gap between context access and context utilization. RECONTEXT is a **training-free inference harness**: it uses model-internal attention signals to build a query-conditioned evidence pool from the original context, then **replays** the selected spans between the context and the question before final generation, recursively refining the pool over R rounds — no training, no external memory, no context pruning. An associative-memory analysis frames context as memory store, question as retrieval cue, attention as cue-trace association, and replay as trace reactivation. On eight long-context datasets at 128K, it achieves the best average rank on Qwen3-4B, Qwen3-8B, and Llama3-8B.

## Progression
- **peer** [Multi-Head Recurrent Memory Agents](260701_Paper_Multi_Head_Recurrent_Memory_Agents.md) · 260701 · [Recursive Language Models](251231_Recursive_Language_Models.md) · 251231 · [HMARS: A Hierarchical Multi-Agent Memory System for Long-Context Reasoning](260603_Paper_HMARS_Hierarchical_Multi_Agent_Memory_System_Long_Context_Reasoning.md) · 260603

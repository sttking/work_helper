# LiveMem: Maintaining Memory State Continuity in Long-Running LLM Inference

**Source** arXiv preprint · 2026-08-03 · [original](https://arxiv.org/abs/2608.02515) · Zhichen Liu, Ruihan Sun, Hengjie Yang, Zipeng Wu, Zhaohan Chen, Xiaofan Zhang, Yang Xu (affiliations not listed on the arXiv abstract page)
**Difficulty** L3 · **Verdict** CORE

## Abstract

Long-running assistants consume interaction streams that eventually **outgrow the context**. Retention, summarization and retrieval all preserve *access to selected history* but **do not provide a persistent state over the full lifecycle when the working context changes**. The paper names the missing capability **state continuity under context turnover**: carrying computation forward through a **fixed-capacity memory state whose lifetime is independent of the active context**. **LiveMem** is an **intrinsic** memory method — it augments a pretrained **full-attention** LLM with a memory state that preserves historical information across the whole lifecycle while the main attention path keeps a **bounded KV window**. Three components make the state load-bearing *after its originating tokens are released*: **context turnover and memory-state maintenance**, **memory-oriented post-training**, and **state-aware serving**. Experiments: LiveMem achieves **leading overall performance among evaluated systems and other intrinsic memory methods**; on **LongMemEval** it answers questions **from the memory state even when the supporting evidence has been evicted from the current context**, and **evidence-distance analysis shows useful information persists beyond the active window**.

## Progression
- **peer** [Intent-Driven Situation Tracking for User-Centric Multi-Turn Agents](260816_Paper_Intent_Driven_Situation_Tracking_For_User_Centric_Multi_Turn_Agents.md) · 260816 · [Learning how to Forget: Fine-tuning for Long-Context Sparse Attention](260820_Paper_Learning_How_To_Forget_Fine_Tuning_For_Long_Context_Sparse_Attention.md) · 260820

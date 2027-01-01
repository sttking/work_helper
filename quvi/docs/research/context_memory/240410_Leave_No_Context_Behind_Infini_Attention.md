# Leave No Context Behind: Efficient Infinite Context Transformers with Infini-attention

**Source** arXiv · 2024-04-10 · [original](https://arxiv.org/abs/2404.07143) · Tsendsuren Munkhdalai, Manaal Faruqui, Siddharth Gopal (Google)
**Difficulty** L3 · **Verdict** CORE

## Abstract

This paper proposes **Infini-attention**, which extends Transformers to **infinitely long inputs** while keeping **memory and compute fixed**. The core idea is to integrate a **compressive memory** into the standard attention mechanism, combining local windowed attention and linear attention over the full context within a single attention layer. It is validated on long-context language modeling (PG19, Arxiv-math), passkey retrieval over 1M-token sequences, and book summarization at 500K length. ⚠️ **Two framings need tightening before the numbers below are read.** (a) The **114× is a compression ratio of *memory parameters* on the language-modeling benchmark** — 1.6M versus Memorizing Transformers' 183M — not a memory saving on BookSum. (b) The 1M passkey result is **not zero-shot**: it requires **fine-tuning on 5K-length inputs for 400 steps**, and the zero-shot numbers are poor.

## Progression
- **prev** [Compressive Transformers for Long-Range Sequence Modelling](191113_Compressive_Transformers_Long_Range_Sequence_Modelling.md) · 191113
- **prev** [Ring Attention with Blockwise Transformers for Near-Infinite Context](231003_Ring_Attention_Blockwise_Transformers_Near_Infinite_Context.md) · 231003
- **prev** [MemGPT: Towards LLMs as Operating Systems](231012_MemGPT_Towards_LLMs_As_Operating_Systems.md) · 231012
- **next** [Neural Paging: Context Management for Turing-Complete Agents](260211_Neural_Paging_Context_Management_Turing_Complete_Agents.md) · 260211
- **see also** [Lost in the Middle: How Language Models Use Long Contexts](230706_lost_in_the_middle.md) · 230706

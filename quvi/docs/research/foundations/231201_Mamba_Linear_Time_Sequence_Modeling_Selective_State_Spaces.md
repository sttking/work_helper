# Mamba: Linear-Time Sequence Modeling with Selective State Spaces

**Source** arXiv preprint (COLM 2024) · 2023-12-01 · [original](https://arxiv.org/abs/2312.00752) · Albert Gu (Carnegie Mellon University), Tri Dao (Princeton University)
**Difficulty** L4 · **Verdict** CORE

## Abstract

Attention, the heart of the Transformer, costs O(n²) in sequence length and is inefficient for long sequences. Existing subquadratic architectures (linear attention, gated convolution, SSM, etc.) failed at **content-based reasoning** on discrete modalities like language. This paper introduces a selective mechanism that **dynamically varies the parameters of an SSM (State Space Model) according to the input**, designs a hardware-aware parallel algorithm, and proposes the **Mamba** architecture, which operates in **linear time (O(n))** while achieving performance equal to or better than the Transformer. Using pure SSM with no attention or MLP blocks, it achieves SOTA on language, audio, and genomics, with inference throughput **5×** higher than the Transformer.

## Progression
- **prev** [Attention Is All You Need](170612_Attention_Is_All_You_Need.md) · 170612
- **prev** [Efficiently Modeling Long Sequences with Structured State Spaces](211101_Efficiently_Modeling_Long_Sequences_S4.md) · 211031
- **next** [Gemini 1.5: Unlocking multimodal understanding across millions of tokens of context](240308_Gemini_1_5_Unlocking_Multimodal_Understanding_Across_Millions_Of_Tokens.md) · 240308
- **next** [Reimagining LLM Memory: Using Context as Training Data Unlocks Models That Learn at Test-Time](../context_memory/260109_blog_nvidia_ttt_e2e_reimagining_llm_memory.md) · 260109 — NVIDIA TTT reframes LLM memory over the selective-state-space lineage

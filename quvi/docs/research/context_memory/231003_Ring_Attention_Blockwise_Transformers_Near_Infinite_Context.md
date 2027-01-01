# Ring Attention with Blockwise Transformers for Near-Infinite Context

**Source** arXiv · 2023-10-03 · [original](https://arxiv.org/abs/2310.01889) · Hao Liu, Matei Zaharia, Pieter Abbeel (UC Berkeley)
**Difficulty** L3 · **Verdict** CORE

## Abstract

This paper proposes **Ring Attention**, which **scales a Transformer's sequence length in proportion to the number of devices**. The core idea is to distribute the sequence across multiple devices and **overlap** blockwise attention computation with **ring-shaped communication** of key-value blocks, achieving near-infinite context processing with no additional communication overhead. It handles context at the **scale of millions of tokens** while maintaining exact attention with no approximation. The scaling law is stated directly: a model trainable at context size `s` on `n` GPUs with blockwise attention and feedforward becomes trainable at `n·s`. The measured improvement factor equals the device count throughout — 8× on 8 GPUs, 32× on 32 GPUs, 256×–512× on TPU pods — and it arrives with negligible MFU overhead.

## Progression
- **prev** [RoFormer: Enhanced Transformer with Rotary Position Embedding](../foundations/210420_RoFormer_Enhanced_Transformer_Rotary_Position_Embedding.md) · 210420
- **next** [Leave No Context Behind: Efficient Infinite Context Transformers with Infini-attention](240410_Leave_No_Context_Behind_Infini_Attention.md) · 240410
- **see also** [Lost in the Middle: How Language Models Use Long Contexts](230706_lost_in_the_middle.md) · 230706 · [Extending Context Window via Positional Interpolation](230627_position_interpolation.md) · 230627

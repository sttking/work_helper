# RoFormer: Enhanced Transformer with Rotary Position Embedding

**Source** Neurocomputing · 2021-04-20 · [original](https://arxiv.org/abs/2104.09864) · Jianlin Su, Yu Lu, Shengfeng Pan, Ahmed Murtadha, Bo Wen, Yunfeng Liu (Zhuiyi Technology Co.)
**Difficulty** L2 · **Verdict** CORE

## Abstract

Proposes **Rotary Position Embedding (RoPE)**, a new approach to position encoding in Transformers. RoPE **encodes absolute position with a rotation matrix while simultaneously inducing an explicit relative-position dependency within self-attention**, unifying the advantages of prior schemes (learnable position embeddings, fixed sinusoidal embeddings, relative position encodings) while remaining simple to implement. Its properties are flexibility with sequence length, decaying inter-token dependency as distance increases, and compatibility with linear self-attention. RoPE was subsequently adopted as the standard position encoding of nearly every major LLM — Llama, GPT-NeoX, PaLM, Gemini, Mistral, Qwen, DeepSeek — and became the **foundation for context-window extension techniques** including Position Interpolation, YaRN and NTK-Aware Scaling. (That adoption history is later context, not a claim of this paper; at publication its own evidence was a +0.2 BLEU, two loss curves, a 3-of-6 GLUE split, and one Chinese long-text task. RoFormer was already integrated into HuggingFace at the time of writing.)

## Progression
- **prev** [Attention Is All You Need](170612_Attention_Is_All_You_Need.md) · 170612
- **next** [Extending Context Window via Positional Interpolation](../context_memory/230627_position_interpolation.md) · 230627
- **next** [Ring Attention with Blockwise Transformers for Near-Infinite Context](../context_memory/231003_Ring_Attention_Blockwise_Transformers_Near_Infinite_Context.md) · 231003
- **next** [What's the deal with mid-training?](../model_training/250102_What_Is_Mid_Training.md) · 250102
- **next** [PaLM: Scaling Language Modeling with Pathways](220405_PaLM_Scaling_Language_Modeling_With_Pathways.md) · 220405
- **next** [LLaMA: Open and Efficient Foundation Language Models](230227_LLaMA_Open_And_Efficient_Foundation_Language_Models.md) · 230227

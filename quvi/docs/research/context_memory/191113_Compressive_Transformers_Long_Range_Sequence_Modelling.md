# Compressive Transformers for Long-Range Sequence Modelling

**Source** arXiv · 2019-11-13 · [original](https://arxiv.org/abs/1911.05507) · Jack W. Rae, Anna Potapenko, Siddhant M. Jayakumar, Timothy P. Lillicrap (DeepMind)
**Difficulty** L2 · **Verdict** CORE

## Abstract

This paper proposes the **Compressive Transformer**, which **compresses past activations and preserves them as long-term memory**. Whereas Transformer-XL (Dai et al., 2019) stores past hidden states in a fixed-size memory but discards the oldest first, the Compressive Transformer **transforms the memory that would be discarded via a compression function and stores it in a secondary memory (compressed memory)**, letting a finite memory reference much longer past context. It achieves 17.1 perplexity on WikiText-103 and 0.97 bpc on Enwik8, and also newly proposes the PG-19 dataset (whole books) that demands long-range dependencies. Beyond language modelling the abstract also claims the model "can model **high-frequency speech** effectively and can be used as a **memory mechanism for RL**, demonstrated on an object matching task" (§5.6, §5.7) — both are recorded below, and the RL result in particular carries the paper's sharpest finding about *why* compression helps.

## Progression
- **next** [MemGPT: Towards LLMs as Operating Systems](231012_MemGPT_Towards_LLMs_As_Operating_Systems.md) · 231012
- **next** [AOI: Context-Aware Multi-Agent Operations via Dynamic Scheduling and Hierarchical Memory Compression](251215_AOI_Context_Aware_Multi_Agent_Operations.md) · 251215
- **next** [PAACE: A Plan-Aware Automated Agent Context Engineering Framework](251218_PAACE_Plan_Aware_Automated_Agent_Context_Engineering.md) · 251218
- **next** [Leave No Context Behind: Efficient Infinite Context Transformers with Infini-attention](240410_Leave_No_Context_Behind_Infini_Attention.md) · 240410
- **see also** [Cognitive Architectures for Language Agents (CoALA)](230905_Cognitive_Architectures_For_Language_Agents.md) · 230905

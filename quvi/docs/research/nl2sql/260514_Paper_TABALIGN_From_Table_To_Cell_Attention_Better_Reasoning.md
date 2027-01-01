# From Table to Cell: Attention for Better Reasoning with TABALIGN

**Source** arXiv preprint · 2026-05-14 · [original](https://arxiv.org/abs/2605.14465) · Tung Sum Thomas Kwok, Zeyong Zhang, Xinyu Wang, Chunhe Wang, Xiaofeng Lin, Hanwei Wu, Lei Ding, Guang Cheng, Zhijiang Guo
**Difficulty** L3 · **Verdict** CORE

## Abstract

Multi-step LLM reasoning fails on tables because there is no **explicit cell-grounding contract** between planning and execution. Existing methods force the planner into left-to-right factorization, which conflicts with a table's permutation invariance, and evaluate intermediate state from the generated text alone, missing cell-level grounding. A pilot study confirms that a diffusion language model (DLM) produces more human-aligned and permutation-stable cell attention than an autoregressive model (a 40.2% median reduction in attention-AUROC variability under row reordering); building on this, TABALIGN proposes a combination of a masked DLM planner + a lightweight TABATTN verifier (trained on 1,600 human-verified attention standards). Across 8 benchmarks it achieves +15.76pp average accuracy over the strongest open-source 8B baseline and a 44.64% speedup in downstream reasoning execution.

## Progression
- **prev** [LinkAlign: Scalable Schema Linking for Real-World Large-Scale Multi-Database Text-to-SQL](250324_LinkAlign_Scalable_Schema_Linking_Real_World_Large_Scale_Multi_Database.md) · 250324

# What Does Context Compression Cost an Agent? Interaction Costs Unrevealed by Task-Completion Metrics

**Source** arXiv preprint · 2026-08-17 · [original](https://arxiv.org/abs/2608.16370) · Shuyu Liu (affiliation not listed on the arXiv abstract page; single author)
**Difficulty** L2 · **Verdict** KEEP
- **Source access**: arXiv abstract page only (no PDF read). The compression method used, the 24-turn environment's construction, the two task settings, the three models beyond GPT-5.5, and the ALFWorld contrast's details are reconstructed from the abstract and are **unverified**.

## Abstract

The paper isolates a cost channel that task-completion metrics are statistically blind to: **compression makes the agent reacquire the state it dropped**. In a controlled **24-turn planning environment** with **three models across two task settings**, retrieval calls rise significantly under compression across all model comparisons while completion does not move. The clearest case is **GPT-5.5**: completion goes from **80% to 85% (p = 1.0)** — i.e. indistinguishable — while **retrieval calls rise from 21.0 to 63.9 (p = .002)**. A **three-fold increase in tool calls at flat completion** is the whole finding. Running the same protocol in **ALFWorld** produced different results, which the author reads as evidence that the effect is **environment-dependent rather than universal** to context shortening.

## Progression
- **next** [Structure for Reading, Prose for Writing: Asymmetric Structural Conditioning in Multi-Agent Document Authoring](260821_Paper_Structure_For_Reading_Prose_For_Writing_Asymmetric_Structural_Conditioning_In_Multi_Agent_Document_Authoring.md) · 260821
- **peer** [Toward Reliable Context Compression for Long-Horizon Agents: An Empirical Study of Execution Instability](260806_Paper_Toward_Reliable_Context_Compression_For_Long_Horizon_Agents_An_Empirical_Study_Of_Execution_Instability.md) · 260806

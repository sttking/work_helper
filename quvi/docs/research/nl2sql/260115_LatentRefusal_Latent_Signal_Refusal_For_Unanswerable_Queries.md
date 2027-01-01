# LatentRefusal: Latent-Signal Refusal for Unanswerable Text-to-SQL Queries

**Source** arXiv · 2026-01-15 · [original](https://arxiv.org/abs/2601.10398) · Xuancheng Ren, Shijing Hu, Zhihui Lu, Jiangqi Huang (**Fudan University**) · Qiang Duan (**Pennsylvania State University, Abington College**)
**Difficulty** L3 · **Verdict** CORE

## Abstract

LLM-based Text-to-SQL systems carry a "hallucination" risk of confidently generating incorrect SQL for **unanswerable queries**. **[BAR-SQL(260115)](260115_BAR_SQL_Boundary_Aware_NL2SQL.md) proposed an approach that internalizes boundary awareness into the model via SFT+GRPO, but it had the limitation of requiring full-model training, making it hard to plug into existing pipelines.** Existing approaches rely on output-level instruction following or uncertainty estimation, but either suffer from low accuracy or high sampling cost. **LatentRefusal** proposes a **latent-signal refusal mechanism** that predicts a query's answerability from the LLM's intermediate hidden activations **before** SQL generation. The core architecture, the **Tri-Residual Gated Encoder (TRGE)**, is a lightweight 19M-parameter probe that suppresses schema noise and amplifies query–schema mismatch signals, achieving an average **88.5% F1** across four benchmarks (identically on both backbones) while adding only **~2.6ms of probe overhead** — end-to-end **54ms**, which the paper reports as **13.7× faster than Semantic Entropy**, though comparable to other single-pass probes (TSV 52ms).

## Progression
- **prev** [SQLHD: Hallucination Detection via Two-Stage Metamorphic Testing](251224_SQLHD_Hallucination_Detection_Metamorphic_Testing.md) · 251224
- **next** [CLUES: Disentangling Ambiguity from Instability in Clinical Text-to-SQL](260212_CLUES_Disentangling_Ambiguity_From_Instability.md) · 260212
- **next** [Two Surfaces of Ambiguity: Complementary Ambiguity Detection for Text-to-SQL](260831_Paper_Two_Surfaces_Of_Ambiguity_Complementary_Detection_For_Text_To_SQL.md) · 260831 — black-box two-surface ambiguity detection vs LatentRefusal's white-box hidden-activation answerability probe on the reliability/boundary-awareness line
- **next** [Knowing Before Answering: Decoding Language Models for Reliable RAG](../context_memory/260827_Paper_Knowing_Before_Answering_Decoding_Language_Models_For_Reliable_RAG.md) · 260827 — same mechanism — a linear probe on intermediate hidden activations gating answerability before generation — applied to retrieved evidence instead of a schema, and extended from a binary to a three-way verdict
- **peer** [What Predicts Correctness in Text-to-SQL? A Selective-Prediction Study](260707_Paper_What_Predicts_Correctness_In_Text_To_SQL_Selective_Prediction_Study.md) · 260707 · [BAR-SQL: Boundary-Aware NL2SQL](260115_BAR_SQL_Boundary_Aware_NL2SQL.md) · 260115

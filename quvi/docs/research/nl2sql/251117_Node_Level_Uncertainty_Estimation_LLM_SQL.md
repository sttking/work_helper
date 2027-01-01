# Node-Level Uncertainty Estimation in LLM-Generated SQL

**Source** arXiv · 2025-11-17 · [original](https://arxiv.org/abs/2511.13984) · Hilaf Hasson, Ruocheng Guo (Intuit AI Research)
**Difficulty** L2 · **Verdict** CORE

## Abstract
This work proposes a practical framework that estimates uncertainty at the level of **individual nodes of a query's Abstract Syntax Tree (AST)** in order to detect errors in LLM-generated SQL. It is a two-stage approach: first, a semantically aware node-labeling algorithm judges per-node AST correctness between the generated SQL and the gold SQL; second, a supervised classifier (LightGBM) using schema-aware features predicts per-node error probability. It achieves an **average AUC improvement of +27.44%** over existing token-log-probability-based methods and maintains robust performance even under cross-database evaluation. This supports targeted repair — selectively fixing only the problematic nodes instead of regenerating the entire query — human-in-the-loop review, and **downstream selective execution** _(added 2026-08-01: the third use named in the abstract, previously dropped — deciding whether to run a query at all based on its node-level risk profile)_.

## Progression
- **next** [What Predicts Correctness in Text-to-SQL? A Selective-Prediction Study](260707_Paper_What_Predicts_Correctness_In_Text_To_SQL_Selective_Prediction_Study.md) · 260707 — method-proposing white-box uncertainty for SQL; this study ranks that whole signal class at the ~0.67 AUROC ceiling
- **see also** [Bayesian Uncertainty Propagation for Agentic RAG Pipelines: A Proof-of-Concept Study on Multi-Hop Question Answering](../context_memory/260701_Paper_Bayesian_Uncertainty_Propagation_Agentic_RAG_Pipelines_Multi_Hop_QA.md) · 260701

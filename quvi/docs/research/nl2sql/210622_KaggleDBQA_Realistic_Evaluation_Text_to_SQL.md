# KaggleDBQA: Realistic Evaluation of Text-to-SQL Parsers

**Source** ACL 2021 · 2021-06-22 · [original](https://arxiv.org/abs/2106.11455) · Chia-Hsuan Lee, Oleksandr Polozov, Matthew Richardson (Microsoft Research)
**Difficulty** L2 · **Verdict** CORE

## Abstract

To diagnose the gap between academic benchmarks (Spider, [WikiSQL (170831)](170831_Seq2SQL_Generating_Structured_Queries_From_Natural_Language.md)) and real deployment environments, this work builds a realistic Text-to-SQL benchmark using **real Web/Kaggle databases** — *"with domain-specific data types, original formatting, and unrestricted questions."* **20 annotators produced 400 questions across 8 databases; 272 remain after filtering.**

🔴

The paper has **three** contributions, in its own order: *"First, we present KaggleDBQA… Second, we **re-examine the choice of evaluation tasks** for text-to-SQL parsers as applied in real-life settings. Finally, we **augment our in-domain evaluation task with database documentation**, a naturally occurring source of implicit domain knowledge."*

🔴 **The headline result is a conjunction, and the document reported only half of it.** The abstract: *"KaggleDBQA presents a challenge to state-of-the-art zero-shot parsers but **a more realistic evaluation setting AND creative use of associated database documentation** boosts their accuracy by over 13.2%, **doubling their performance**."* The doubling is **13.56% → 26.77%**, and it requires **both** the task change (few-shot fine-tuning + adaptation) and documentation. **Documentation on its own slightly *lowers* accuracy in both settings** — see Table 4 below.

## Progression
- **prev** [Seq2SQL: Generating Structured Queries from Natural Language using Reinforcement Learning](170831_Seq2SQL_Generating_Structured_Queries_From_Natural_Language.md) · 170831
- **prev** [SmBoP: Semi-autoregressive Bottom-up Semantic Parsing](201023_SmBoP_Semi_Autoregressive_Bottom_Up_Semantic_Parsing.md) · 201023
- **prev** [Bridging Textual and Tabular Data for Cross-Domain Text-to-SQL Semantic Parsing (BRIDGE)](201223_BRIDGE_Bridging_Textual_And_Tabular_Data_Text_to_SQL.md) · 201223
- **next** [Combining Small Language Models and Large Language Models for Zero-Shot NL2SQL](230615_ZeroNL2SQL_Combining_SLMs_And_LLMs_For_Zero_Shot_NL2SQL.md) · 230615

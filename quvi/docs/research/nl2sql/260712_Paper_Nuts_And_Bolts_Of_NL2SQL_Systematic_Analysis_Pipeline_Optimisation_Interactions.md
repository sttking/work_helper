# The Nuts and Bolts of Natural Language to SQL Translation: A Systematic Analysis of Model Pipeline Optimisation Approaches and their Interactions

**Source** arXiv preprint · 2026-07-12 · [original](https://arxiv.org/abs/2607.10911) · Filip Klubička, Vasudevan Nedumpozhimana, Sneha Rautmare, John D. Kelleher (**ADAPT Research Centre, Trinity College Dublin**); Bora Caglayan, Mingxue Wang (**Huawei Ireland Research Centre**)
**Difficulty** L3 · **Verdict** CORE

## Abstract

In the age of large language models, Natural Language to SQL (NL2SQL) translation remains an open problem with many useful applications. This paper explores the **interactions** between several NL2SQL pipeline extensions with the goal of inspiring more lightweight models. It integrates four extensions — the NatSQL intermediate representation, a preprocessing step, a fine-tuning step based on synthetic data, and a novel reranker model that improves SQL selection in the final decoding beam — and studies them not in isolation but *combinatorially*. The central instrument is an ablation study supplemented by a **Shapley-value analysis**, run over two backbone architectures, **SmBoP** and **RASAT**. The headline result is negative-in-a-useful-way: **simply combining all extensions does not yield the best result.** Each extension's impact depends on its interaction with the baseline system and with the other extensions, so the community's habit of reporting per-component gains in isolation systematically mispredicts the behavior of a stacked pipeline.

## Progression
- **prev** [Natural SQL: Making SQL Easier to Infer from Natural Language Specifications (NatSQL)](210911_NatSQL_Making_SQL_Easier_To_Infer_From_Natural_Language.md) · 210911 — IR studied as extension; measures its marginal Shapley value vs isolated gain
- **prev** [Synthesizing Text-to-SQL Data from Weak and Strong LLMs (SENSE)](240806_SENSE_Synthesizing_Text_to_SQL_Data_Weak_Strong_LLMs.md) · 240806 — synthetic-data FT lineage; treated as one player with conditional payoff
- **prev** [Text-to-SQL Empowered by Large Language Models: A Benchmark Evaluation (DAIL-SQL)](230829_DAIL_SQL_Text_to_SQL_Empowered_By_LLMs_Benchmark.md) · 230829 — design-space-study genre applied to pipeline extensions with interaction accounting
- **see also** [SmBoP: Semi-autoregressive Bottom-up Semantic Parsing](201023_SmBoP_Semi_Autoregressive_Bottom_Up_Semantic_Parsing.md) · 201023 · [RASAT: Integrating Relational Structures into Pretrained Seq2Seq Model for Text-to-SQL](220514_RASAT_Integrating_Relational_Structures_Pretrained_Seq2Seq.md) · 220514

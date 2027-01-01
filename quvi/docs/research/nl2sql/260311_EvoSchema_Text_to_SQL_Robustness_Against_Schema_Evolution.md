# EvoSchema: Towards Text-to-SQL Robustness Against Schema Evolution

**Source** VLDB 2025 · 2026-03-11 · [original](https://arxiv.org/abs/2603.10697) · Tianshu Zhang, Kun Qian, Siddhartha Sahai, Yuan Tian, Shaddy Garg, Huan Sun, Yunyao Li
**Difficulty** L4 · **Verdict** CORE

## Abstract

Real-world DB schemas continuously evolve as requirements change, but existing Text-to-SQL models are trained on fixed schemas and degrade when the schema changes. EvoSchema systematically classifies **10 schema-evolution types** (5 column-level + 5 table-level) and, building on them, presents a comprehensive benchmark for evaluating and improving robustness. Key finding: **table-level changes affect performance far more than column-level changes**, and models trained on EvoSchema's diverse schema variations become markedly more robust by reducing their reliance on spurious patterns. Built on the BIRD dataset; evaluates both open-source and closed LLMs.

## Progression
- **prev** [SQLCoder 2: Technical Insights for Fine-Tuning and Dataset Generation](240201_blog_defog_sqlcoder2_technical_details.md) · 240201
- **prev** [RSL-SQL: Robust Schema Linking in Text-to-SQL Generation](241031_RSL_SQL_Robust_Schema_Linking_Text_to_SQL.md) · 241031
- **prev** [NL2SQL-BUGs: A Benchmark for Detecting Semantic Errors](250315_NL2SQL_BUGs_Semantic_Error_Benchmark.md) · 250315
- **prev** [Schema-R1: A Reasoning Training Approach for Schema Linking](250613_Schema_R1_Reasoning_Training_For_Schema_Linking.md) · 250613
- **prev** [AutoLink: Autonomous Schema Exploration for Scalable Schema Linking](251121_AutoLink_Autonomous_Schema_Exploration_For_Scalable_Schema_Linking.md) · 251121
- **next** [Beyond Static Rules: Automated Discovery of Latent Vulnerabilities in Text-to-SQL](260704_Paper_Beyond_Static_Rules_Automated_Discovery_Latent_Vulnerabilities_Text_To_SQL.md) · 260704 — static 10-type schema-evolution perturbations vs SAGE's adaptive schema-scope search
- **next** [LLM NL2SQL Robustness: Surface Noise vs. Linguistic Variation in Traditional and Agentic Settings](260317_NL2SQL_Robustness_Surface_Noise_Vs_Linguistic_Variation.md) · 260317
- **peer** [Same Data, Different Schemas: Robustness of LLM-based Text-to-SQL](260525_Paper_Same_Data_Different_Schemas_Robustness_LLM_Text_to_SQL.md) · 260525

# Dr.Spider: A Diagnostic Evaluation Benchmark towards Text-to-SQL Robustness

**Source** ICLR 2023 · 2023-01-21 · [original](https://arxiv.org/abs/2301.08881) · Shuaichen Chang, Jun Wang, Mingwen Dong, Lin Pan, Henghui Zhu, Alexander Hanbo Li, Wuwei Lan, Sheng Zhang, Jiarong Jiang, Joseph Lilien, Steve Ash, William Yang Wang, Zhiguo Wang, Vittorio Castelli, Patrick Ng, Bing Xiang (AWS AI Labs, UC Santa Barbara)
**Difficulty** L4 · **Verdict** CORE

## Abstract

Proposes a comprehensive robustness evaluation framework based on the Spider benchmark. It designs 17 perturbations across three axes — DB, natural-language question, and SQL query — to diagnose model vulnerabilities from multiple angles. It leverages large pre-trained LMs to generate diverse question variations that simulate human behavior. Even the best model shows a performance drop of 14.0% overall and 50.7% on the hardest perturbation, exposing serious robustness problems in text-to-SQL models.

## Progression
- **prev** [Intriguing properties of neural networks](../foundations/131221_Intriguing_Properties_Of_Neural_Networks.md) · 131221
- **next** [Beyond Static Rules: Automated Discovery of Latent Vulnerabilities in Text-to-SQL](260704_Paper_Beyond_Static_Rules_Automated_Discovery_Latent_Vulnerabilities_Text_To_SQL.md) · 260704 — NL-Robustness: SAGE auto-discovery loop replaces Dr.Spider fixed 17-type perturbation taxonomy (Abstract lineage)
- **next** [LLM NL2SQL Robustness: Surface Noise vs. Linguistic Variation in Traditional and Agentic Settings](260317_NL2SQL_Robustness_Surface_Noise_Vs_Linguistic_Variation.md) · 260317
- **next** [Combining Small Language Models and Large Language Models for Zero-Shot NL2SQL](230615_ZeroNL2SQL_Combining_SLMs_And_LLMs_For_Zero_Shot_NL2SQL.md) · 230615
- **next** [A Multi-agent Text2SQL Framework using SLMs and Execution Feedback (MATS)](251221_Multi_agent_Text2SQL_Framework_using_SLMs_and_Execution_Feedback.md) · 251221
- **next** [DIVER: Robust Text-to-SQL with Dynamic Interactive Value Linking and Evidence Reasoning](260212_DIVER_Robust_Text_to_SQL_With_Dynamic_Value_Linking.md) · 260212
- **next** [IndicDB -- Benchmarking Multilingual Text-to-SQL Capabilities in Indian Languages](260415_IndicDB_Benchmarking_Multilingual_Text_to_SQL_Indian_Languages.md) · 260415
- **next** [Solid-SQL: Enhanced Schema-linking based In-context Learning for Robust Text-to-SQL](241217_Solid_SQL_Enhanced_Schema_Linking_ICL_Robust_Text_to_SQL.md) · 241217 — NL-Robustness: Dr.Spider diagnoses the perturbation drop, Solid-SQL supplies the remedy
- **peer** [Same Data, Different Schemas: Robustness of LLM-based Text-to-SQL](260525_Paper_Same_Data_Different_Schemas_Robustness_LLM_Text_to_SQL.md) · 260525

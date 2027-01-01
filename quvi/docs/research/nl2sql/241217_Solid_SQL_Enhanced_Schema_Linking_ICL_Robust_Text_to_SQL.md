# Solid-SQL: Enhanced Schema-linking based In-context Learning for Robust Text-to-SQL

**Source** COLING 2025 · 2024-12-17 · [original](https://arxiv.org/abs/2412.12522) · Geling Liu, Yunzhi Tan, Ruichao Zhong, Yuanzhen Xie, Lingchen Zhao, Qian Wang, Bo Hu, Zang Li
**Difficulty** L2 · **Verdict** CORE

## Abstract

Addresses the robustness problem in which LLM-based Text-to-SQL systems show high accuracy on standard benchmarks but suffer large accuracy drops under adversarial perturbations ([adversarial perturbation (131221)](../foundations/131221_Intriguing_Properties_Of_Neural_Networks.md)). **Where [Dr.Spider (230121)](230121_Dr_Spider_Diagnostic_Evaluation_Text_to_SQL_Robustness.md) established this problem diagnostically — 17 perturbation types across the DB / NL-question / SQL axes, with the best model dropping 14.0% overall and 50.7% on the hardest perturbation — Solid-SQL turns the diagnosis into a remedy, hardening the schema-linking and example-retrieval stages rather than only measuring the drop.** **Solid-SQL** is a *pre-processing pipeline* with three key techniques: (1) a **robust schema-linking model trained on LLM-augmented data**, (2) a **2-round structural-similarity example retrieval strategy based on question skeletons and SQL skeletons**, and (3) an **explicit attention ("focus on") prompt mechanism** that emphasizes the linked schema without truncating the full schema. It achieves 82.1% execution accuracy on Spider (Llama3-70b) and 58.9% on BIRD (GPT-4), and records an average **11.6% improvement** over baselines on the perturbed **Spider-Syn, Spider-Realistic, and Dr.Spider** benchmarks.

## Progression
- **prev** [Intriguing properties of neural networks](../foundations/131221_Intriguing_Properties_Of_Neural_Networks.md) · 131221
- **prev** [Dr.Spider: A Diagnostic Evaluation Benchmark towards Text-to-SQL Robustness](230121_Dr_Spider_Diagnostic_Evaluation_Text_to_SQL_Robustness.md) · 230121 — NL-Robustness: Dr.Spider diagnoses the perturbation drop, Solid-SQL supplies the remedy
- **prev** [DIN-SQL: Decomposed In-Context Learning of Text-to-SQL with Self-Correction](230421_DIN_SQL_Decomposed_In_Context_Learning_Text_to_SQL.md) · 230421 — named in Solid-SQL differentiation table: decomposition without adversarial robustness
- **prev** [Text-to-SQL Empowered by Large Language Models: A Benchmark Evaluation (DAIL-SQL)](230829_DAIL_SQL_Text_to_SQL_Empowered_By_LLMs_Benchmark.md) · 230829 — named in differentiation table; two-round question/SQL-skeleton retrieval extends DAIL Selection
- **prev** [RESDSQL: Decoupling Schema Linking and Skeleton Parsing for Text-to-SQL](230212_RESDSQL_Decoupling_Schema_Linking_And_Skeleton_Parsing.md) · 230212 — named in differentiation table: fixed training data vs LLM-augmented adversarial data
- **prev** [C3: Zero-shot Text-to-SQL with ChatGPT](230714_C3_Zero_Shot_Text_to_SQL_With_ChatGPT.md) · 230714 — named in differentiation table: minimize-schema-linking vs strengthen-schema-linking
- **next** [Memo-SQL: Structured Decomposition and Experience-Driven Self-Correction for Training-Free NL2SQL](260115_Memo_SQL_Structured_Decomposition_And_Experience_Driven_Self_Correction.md) · 260115
- **next** [LLM NL2SQL Robustness: Surface Noise vs. Linguistic Variation in Traditional and Agentic Settings](260317_NL2SQL_Robustness_Surface_Noise_Vs_Linguistic_Variation.md) · 260317
- **next** [When Retrieval Metrics Mislead: Measuring Policy Signal in Long-Horizon Tool-Use Agents](../agent_evaluation/260622_Paper_When_Retrieval_Metrics_Mislead_Measuring_Policy_Signal_In_Long_Horizon_Tool_Use_Agents.md) · 260622
- **peer** [Same Data, Different Schemas: Robustness of LLM-based Text-to-SQL](260525_Paper_Same_Data_Different_Schemas_Robustness_LLM_Text_to_SQL.md) · 260525 · [Robust Active Learning for Few-Shot Example Selection in Text-to-SQL](260608_Paper_Robust_Active_Learning_Few_Shot_Example_Selection_Text_To_SQL.md) · 260608
- **see also** [EviLink: Multi-Path Schema Linking with Uncertainty-Guided Evidence Acquisition for Large-Scale Text-to-SQL](260528_EviLink_Multi_Path_Schema_Linking_Uncertainty_Guided_Evidence_Acquisition.md) · 260528

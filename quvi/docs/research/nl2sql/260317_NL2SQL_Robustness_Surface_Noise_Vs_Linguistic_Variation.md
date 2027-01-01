# LLM NL2SQL Robustness: Surface Noise vs. Linguistic Variation in Traditional and Agentic Settings

**Source** arXiv · 2026-03-17 · [original](https://arxiv.org/abs/2603.17017) · Lifu Tu, Rongguang Wang, Tao Sheng, Sujjith Ravi, Dan Roth — **all five at Oracle AI**
**Difficulty** L2 · **Verdict** CORE

## Abstract

A study that systematically evaluates the robustness of NL2SQL systems, classifying **about 10 perturbation types** into surface noise (character-level corruption) and linguistic variation (lexical/grammatical variation). **Where [EvoSchema (260311)](260311_EvoSchema_Text_to_SQL_Robustness_Against_Schema_Evolution.md) isolated robustness to *schema* evolution (table/column changes), this study turns to the orthogonal *user-query* axis and adds the finding that the traditional and agentic pipelines break on opposite perturbation types.** It tests recent models such as Grok-4.1, Gemini-3-Pro, Claude-Opus-4.6, and GPT-5.2 in both **traditional pipeline** and **agentic setting**, revealing that the two approaches are vulnerable to different perturbation types. Surface-level noise causes a larger performance drop in the traditional pipeline, while linguistic variation is a greater challenge in the agentic setting.

## Progression
- **prev** [Dr.Spider: A Diagnostic Evaluation Benchmark towards Text-to-SQL Robustness](230121_Dr_Spider_Diagnostic_Evaluation_Text_to_SQL_Robustness.md) · 230121
- **prev** [EvoSchema: Towards Text-to-SQL Robustness Against Schema Evolution](260311_EvoSchema_Text_to_SQL_Robustness_Against_Schema_Evolution.md) · 260311
- **prev** [Solid-SQL: Enhanced Schema-linking based In-context Learning for Robust Text-to-SQL](241217_Solid_SQL_Enhanced_Schema_Linking_ICL_Robust_Text_to_SQL.md) · 241217
- **prev** [NL2SQL-BUGs: A Benchmark for Detecting Semantic Errors](250315_NL2SQL_BUGs_Semantic_Error_Benchmark.md) · 250315
- **next** [Beyond Static Rules: Automated Discovery of Latent Vulnerabilities in Text-to-SQL](260704_Paper_Beyond_Static_Rules_Automated_Discovery_Latent_Vulnerabilities_Text_To_SQL.md) · 260704 — fixed perturbation taxonomy replaced by self-evolving automated discovery
- **next** [SQLStructEval: Structural Evaluation of LLM Text-to-SQL Generation](260408_SQLStructEval_Structural_Evaluation_LLM_Text_to_SQL.md) · 260408
- **peer** [TRUST-SQL: Tool-Integrated Multi-Turn Reinforcement Learning for Text-to-SQL over Unknown Schemas](260317_TRUST_SQL_Tool_Integrated_Multi_Turn_RL_Text_to_SQL.md) · 260317
- **see also** [Pervasive Annotation Errors Break Text-to-SQL Benchmarks and Leaderboards](260118_Paper_Pervasive_Annotation_Errors_Break_Text_To_SQL_Benchmarks_And_Leaderboards.md) · 260118

# Synthesizing Text-to-SQL Data from Weak and Strong LLMs (SENSE)

**Source** ACL 2024 · 2024-08-06 · [original](https://arxiv.org/abs/2408.03256) · Jiaxi Yang, Binyuan Hui, Min Yang, Jian Yang, Junyang Lin, Chang Zhou (**Shenzhen Institute of Advanced Technology, CAS**; **UCAS**; Alibaba Group)
**Difficulty** L2 · **Verdict** CORE

## Abstract

**In the context where [CodeS(240226)](240226_CodeS_Open_Source_Language_Models_Text_to_SQL.md) built an open-source model via SQL-specialized pre-training,** this is a data-synthesis method to narrow the text-to-SQL performance gap between open-source and commercial LLMs. It combines correct SQL from a **Strong LLM** (GPT-4) with error information from a **Weak LLM** (open-source) to generate training data, and applies preference learning. The resulting **SENSE** model achieves open-source SOTA on Spider and BIRD.

## Progression
- **prev** [SQLCoder 2: Technical Insights for Fine-Tuning and Dataset Generation](240201_blog_defog_sqlcoder2_technical_details.md) · 240201
- **prev** [CodeS: Towards Building Open-source Language Models for Text-to-SQL](240226_CodeS_Open_Source_Language_Models_Text_to_SQL.md) · 240226
- **next** [Integrating Reasoning and Generalization in Text-to-SQL via Self-Enhanced Fine-Tuning](260614_Paper_Integrating_Reasoning_And_Generalization_In_Text_To_SQL_Via_Self_Enhanced_Fine_Tuning.md) · 260614 — The weak → strong self-improvement lineage, a self-SFT loop instead of data synthesis
- **next** [The Nuts and Bolts of Natural Language to SQL Translation: A Systematic Analysis of Model Pipeline Optimisation Approaches and their Interactions](260712_Paper_Nuts_And_Bolts_Of_NL2SQL_Systematic_Analysis_Pipeline_Optimisation_Interactions.md) · 260712 — synthetic-data FT lineage; treated as one player with conditional payoff
- **next** [SPOC-SQL: Stage-wise Preference Optimization for Controllable Text-to-SQL](260824_Paper_SPOC_SQL_Stage_Wise_Preference_Optimization_For_Controllable_Text_To_SQL.md) · 260824 — whole-query weak/strong preference pairs; this moves them per stage
- **next** [VCoT-SQL: Enhancing Text-to-SQL Generation through Dual Chain-of-Thought Validation Training](../model_training/261031_Paper_VCoT_SQL_Enhancing_Text_to_SQL_Generation_Through_Dual_Chain_of_Thought_Validation_Training.md) · 261031 — SENSE synthesizes from a strong GPT-4 teacher plus weak-model errors; VCoT-SQL's 7B step-verified synthesis beats 72B and proprietary teachers

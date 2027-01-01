# SPOC-SQL: Stage-wise Preference Optimization for Controllable Text-to-SQL

**Source** arXiv preprint · 2026-08-24 · [original](https://arxiv.org/abs/2608.22772) · Yingnan Chen, Chun Ding, Tianshi Xu, Xu Yang, Si Wu (affiliations not listed on the arXiv abstract page)
**Difficulty** L3 · **Verdict** KEEP
- **Source access**: arXiv abstract page only (no PDF read). The identity of the four subtasks, the preference-pair construction, the base models, the benchmarks, and every reported number are **not stated in the abstract and are therefore unverified**; the abstract reports its result qualitatively ("consistently improves performance") with no figures.

## Abstract

Text-to-SQL requires **multi-stage structured reasoning** over schemas and query constraints, yet existing methods treat it as **single-step generation**: the model optimizes whole SQL sequences without targeted feedback at key decision points, and offers no way to interact with or control the intermediate generation process. **SPOC-SQL** decomposes the task into **four sequential subtasks following standard SQL execution logic** and designs **stage-specific optimization strategies** so the model learns each key decision. The core mechanism is **fine-grained preference optimization applied at key decision points across SQL stages**, aimed at strengthening structured decision-making during query construction. A **structured decomposition strategy** additionally enables **stage-wise intervention and correction through explicit intermediate representations**, yielding more controllable and reliable generation. Experiments report that incorporating **stage-wise human knowledge consistently improves performance**, validating stage-perception controllable generation.

## Progression
- **prev** [Synthesizing Text-to-SQL Data from Weak and Strong LLMs (SENSE)](240806_SENSE_Synthesizing_Text_to_SQL_Data_Weak_Strong_LLMs.md) · 240806 — whole-query weak/strong preference pairs; this moves them per stage
- **prev** [SERL-SQL: Selective Hindsight Distillation for Text-to-SQL Reinforcement Agentic Learning](260801_Paper_SERL_SQL_Selective_Hindsight_Distillation_For_Text_To_SQL_Reinforcement_Agentic_Learning.md) · 260801
- **peer** [CAPER: Clause-Aligned Process Supervision for Text-to-SQL](260602_CAPER_Clause_Aligned_Process_Supervision_Text_to_SQL.md) · 260602 · [Every Step Counts: Step-Level Credit Assignment for Tool-Integrated Text-to-SQL](260506_FineStep_Step_Level_Credit_Assignment_Tool_Integrated_Text_to_SQL.md) · 260506 · [Reward-SQL: Boosting Text-to-SQL via Stepwise Reasoning and Process-Supervised Rewards](250504_Reward_SQL_Process_Supervised_Rewards_For_Text_to_SQL.md) · 250504

# Text-to-SQL Empowered by Large Language Models: A Benchmark Evaluation

**Source** VLDB 2024 · 2023-08-29 · [original](https://arxiv.org/abs/2308.15363) · Dawei Gao, Haibin Wang, Yaliang Li, Xiuyu Sun, Yichen Qian, Bolin Ding, Jingren Zhou (Alibaba Group, DAMO Academy)
**Difficulty** L2 · **Verdict** CORE

## Abstract

**Amid the emergence of various ICL approaches such as [DIN-SQL(230421)](230421_DIN_SQL_Decomposed_In_Context_Learning_Text_to_SQL.md)'s decomposition and [C3 (230714)](230714_C3_Zero_Shot_Text_to_SQL_With_ChatGPT.md)'s zero-shot,** this study systematically benchmarks prompt engineering for LLM-based text-to-SQL along three dimensions (question representation, example selection, example organization). Its integrated **DAIL-SQL** solution achieves **86.6%** EX on the Spider leaderboard (86.2 without self-consistency), ranking #1 at the time. **DAIL Selection** (question embedding + SQL-skeleton similarity) and **DAIL Organization** (question–SQL pairs without schema) together improve token efficiency and accuracy. _(Corrected: the winning organization is DAIL Organization, not the "SQL-Only" baseline.)_

## Progression
- **prev** [DIN-SQL: Decomposed In-Context Learning of Text-to-SQL with Self-Correction](230421_DIN_SQL_Decomposed_In_Context_Learning_Text_to_SQL.md) · 230421
- **prev** [StructGPT: A General Framework for Large Language Model to Reason over Structured Data](230509_StructGPT_General_Framework_LLM_Reason_Structured_Data.md) · 230516
- **prev** [C3: Zero-shot Text-to-SQL with ChatGPT](230714_C3_Zero_Shot_Text_to_SQL_With_ChatGPT.md) · 230714
- **next** [ZAS-SQL: Distilling Rules from Failures for Zero-Shot Text-to-SQL](260606_Paper_ZAS_SQL_Distilling_Rules_From_Failures_For_Zero_Shot_Text_To_SQL.md) · 260606 — few-shot baseline (Spider 86.6%) — a new prose edge from linkification
- **next** [ACT-SQL: In-Context Learning for Text-to-SQL with Automatically-Generated Chain-of-Thought](231026_ACT_SQL_Auto_CoT_Text_to_SQL.md) · 231026
- **next** [MCS-SQL: Leveraging Multiple Prompts and Multiple-Choice Selection For Text-to-SQL](240513_MCS_SQL_Multiple_Prompts_Multiple_Choice_Selection.md) · 240513
- **next** [The Dawn of Natural Language to SQL: Are We Fully Ready? (NL2SQL360)](240603_NL2SQL360_Dawn_Natural_Language_to_SQL.md) · 240603
- **next** [E-SQL: Direct Schema Linking via Question Enrichment in Text-to-SQL](240925_E_SQL_Direct_Schema_Linking_Question_Enrichment.md) · 240925
- **next** [CHASE-SQL: Multi-Path Reasoning and Preference Optimized Candidate Selection in Text-to-SQL](241002_CHASE_SQL_Multi_Path_Reasoning_Preference_Selection.md) · 241002
- **next** [Learning Metadata-Agnostic Representations for Text-to-SQL In-Context Example Selection](241017_MARLO_Metadata_Agnostic_Representations_Text_to_SQL_ICL_Example_Selection.md) · 241017
- **next** [PET-SQL: A Prompt-Enhanced Two-Round Refinement of Text-to-SQL with Cross-consistency](240313_PET_SQL_Prompt_Enhanced_Two_Round_Refinement_Text_to_SQL.md) · 240313
- **next** [The Nuts and Bolts of Natural Language to SQL Translation: A Systematic Analysis of Model Pipeline Optimisation Approaches and their Interactions](260712_Paper_Nuts_And_Bolts_Of_NL2SQL_Systematic_Analysis_Pipeline_Optimisation_Interactions.md) · 260712 — design-space-study genre applied to pipeline extensions with interaction accounting
- **next** [SQL-of-Thought: Multi-agentic Text-to-SQL with Guided Error Correction](250830_SQL_of_Thought_Multi_agentic_Text_to_SQL.md) · 250830
- **next** [Solid-SQL: Enhanced Schema-linking based In-context Learning for Robust Text-to-SQL](241217_Solid_SQL_Enhanced_Schema_Linking_ICL_Robust_Text_to_SQL.md) · 241217 — named in differentiation table; two-round question/SQL-skeleton retrieval extends DAIL Selection
- **next** [A Practical Guide to Implementing Text-to-SQL LLMs in Enterprises](240130_blog_defog_practical_guide_enterprise_text_to_sql.md) · 240130 — same: DAIL-SQL prompt design space as the benchmark-optimizing contemporary the post contrasts with

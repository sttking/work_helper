# NL2SQL-BUGs: A Benchmark for Detecting Semantic Errors in NL2SQL Translation

**Source** arXiv · 2025-03-15 · [original](https://arxiv.org/abs/2503.11984) · Xinyu Liu, Shuyu Shen, Boyan Li, Nan Tang, Yuyu Luo — all **HKUST (Guangzhou)**
**Difficulty** L4 · **Verdict** CORE

## Abstract
This work addresses the problem that even SOTA models frequently generate semantically incorrect SQL. **Building on the foundation where [NL2SQL360 (240603)](240603_NL2SQL360_Dawn_Natural_Language_to_SQL.md) established the starting point of the NL-15 evaluation family with a multi-axis evaluation framework, it classifies output bugs into a 9-cat/31-sub taxonomy and adds 2,018 expert-annotated instances, extending the framework to an axis that analyzes the quality of the SQL output itself.** It presents a 2-tier error taxonomy composed of 9 primary categories and 31 subcategories, and builds a benchmark of 2,018 expert-annotated instances. LLMs' semantic-error detection accuracy averages only 75.16%, and it additionally discovers 106 previously undetected annotation errors in the [BIRD (230504)](230504_BIRD_Big_Bench_Large_Scale_Database_Text_to_SQL.md) dataset.

## Progression
- **prev** [Can LLM Already Serve as A Database Interface? A Big Bench for Large-Scale Database Grounded Text-to-SQL (BIRD)](230504_BIRD_Big_Bench_Large_Scale_Database_Text_to_SQL.md) · 230504
- **prev** [Teaching Large Language Models to Self-Debug](230405_Self_Debugging_Teaching_LLMs_To_Self_Debug.md) · 230411
- **prev** [The Dawn of Natural Language to SQL: Are We Fully Ready? (NL2SQL360)](240603_NL2SQL360_Dawn_Natural_Language_to_SQL.md) · 240603
- **next** [SQL-of-Thought: Multi-agentic Text-to-SQL with Guided Error Correction](250830_SQL_of_Thought_Multi_agentic_Text_to_SQL.md) · 250830
- **next** [ErrorLLM: Modeling SQL Errors for Text-to-SQL Refinement](260304_ErrorLLM_Modeling_SQL_Errors_For_Text_to_SQL_Refinement.md) · 260304
- **next** [SpotIt+: Verification-based Text-to-SQL Evaluation with Database Constraints](260304_SpotIt_Plus_Verification_Based_Text_to_SQL_Evaluation.md) · 260304
- **next** [SQLHD: Hallucination Detection via Two-Stage Metamorphic Testing](251224_SQLHD_Hallucination_Detection_Metamorphic_Testing.md) · 251224
- **next** [EvoSchema: Towards Text-to-SQL Robustness Against Schema Evolution](260311_EvoSchema_Text_to_SQL_Robustness_Against_Schema_Evolution.md) · 260311
- **next** [An Efficient and Effective Evaluator for Text2SQL Models on Unseen and Unlabeled Data (FusionSQL)](260308_FusionSQL_Efficient_Evaluator_For_Text2SQL.md) · 260308
- **next** [LLM NL2SQL Robustness: Surface Noise vs. Linguistic Variation in Traditional and Agentic Settings](260317_NL2SQL_Robustness_Surface_Noise_Vs_Linguistic_Variation.md) · 260317
- **next** [Pervasive Annotation Errors Break Text-to-SQL Benchmarks and Leaderboards](260118_Paper_Pervasive_Annotation_Errors_Break_Text_To_SQL_Benchmarks_And_Leaderboards.md) · 260118
- **next** [Why, Where, How: Taxonomy-guided Error Grounding for Code Repair in NL2SQL](261004_Paper_Why_Where_How_Taxonomy_Guided_Error_Grounding_For_Code_Repair_In_NL2SQL.md) · 261004 — NL2SQL-BUGs supplies the semantic-error taxonomy and the annotated incorrect queries TEG repairs

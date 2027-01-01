# MCI-SQL: Text-to-SQL with Metadata-Complete Context and Intermediate Correction

**Source** arXiv · 2026-03-11 · [original](https://arxiv.org/abs/2603.13390) · Qin Wang, Youhuan Li, Suixi Lin, Zhuo Tang, Kenli Li, Peng Peng (**Hunan University**); Quanqing Xu, Chuanhui Yang (**OceanBase, Ant Group**) — **code + BIRD-clear released on GitHub**
**Difficulty** L2 · **Verdict** CORE
> ⚠️ **The paper has four contributions, not two.** The document records Metadata-Complete Context and Intermediate Correction. The abstract also claims *"effective optimizations in subsequent **SQL alignment and selection** phases"*, and both have their own method sections (§3.4 Rule-Guided SQL Alignment, §3.5 Multi-Granular Metadata SQL Selection) and ablation rows.
>
> 🔴 **The headline BIRD-clear result was missing entirely**: on BIRD-clear, *"MCI-SQL outperforms baselines by **8.47 percentage points** in execution accuracy"* — a far larger margin than on stock BIRD, which is the paper's argument that annotation errors were masking real differences.

## Abstract

A framework that simultaneously addresses the accuracy of column filtering and reasoning errors during SQL generation in Text-to-SQL. **Metadata-Complete Context** provides complete metadata for each column — table name, data type, description, value distribution, etc. — to improve the accuracy of column selection. The **Intermediate Correction** mechanism verifies the intermediate results of generated SQL to correct reasoning errors in advance. It achieves dev 74.45% and test 76.41% Execution Accuracy on the BIRD benchmark, and also releases **BIRD-clear** (412 manually verified samples) with annotation errors corrected.

## Progression
- **prev** [The Key to Making Text-to-SQL Work](240226_blog_numbers_station_key_making_text_to_sql_work.md) · 240226
- **prev** [Pervasive Annotation Errors Break Text-to-SQL Benchmarks and Leaderboards](260118_Paper_Pervasive_Annotation_Errors_Break_Text_To_SQL_Benchmarks_And_Leaderboards.md) · 260118
- **prev** [ErrorLLM: Modeling SQL Errors for Text-to-SQL Refinement](260304_ErrorLLM_Modeling_SQL_Errors_For_Text_to_SQL_Refinement.md) · 260304

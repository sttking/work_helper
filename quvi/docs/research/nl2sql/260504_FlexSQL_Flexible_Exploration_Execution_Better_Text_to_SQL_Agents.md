# FlexSQL: Flexible Exploration and Execution Make Better Text-to-SQL Agents

**Source** arXiv preprint · 2026-05-04 · [original](https://arxiv.org/abs/2605.02815) · Quang Hieu Pham, Yang He, Ping Nie, Canwen Xu, Davood Rafiei, Yuepeng Wang, Xi Ye, Jocelyn Qiaochu Chen
**Difficulty** L2 · **Verdict** CORE

## Abstract

Text-to-SQL operating over large analytical databases requires complex schema exploration, disambiguation of ambiguous queries, and grounding in real data. Existing systems are bound to a fixed pipeline that performs schema retrieval once and thereafter looks at the database again only in a post-hoc repair stage, leaving little room to recover from early mistakes. FlexSQL takes as its core design principle a **flexible database interaction** that can, at any point during reasoning, explore schema structure, inspect data values, and run verification queries. To cover diverse query interpretations it generates multiple execution plans, implements each plan in SQL or Python depending on the task, and applies a two-tiered repair that backtracks from a code-stage error to a plan-stage revision. On Spider2-Snow it achieves 65.4% with gpt-oss-120b, surpassing strong baselines that use larger models such as gpt-o3 and DeepSeek-R1, and when integrated into a general coding agent (a Claude Code skill) it shows a relative improvement of over 10%.

## Progression
- **prev** [Companion Agents: A Table-Information Mining Paradigm for Text-to-SQL](251217_Companion_Agents_Table_Information_Mining.md) · 251217
- **prev** [PV-SQL: Synergizing Database Probing and Rule-based Verification for Text-to-SQL Agents](260419_PV_SQL_Database_Probing_Rule_Based_Verification_Text_to_SQL.md) · 260419
- **next** [LEAF-SQL: Level-wise Exploration with Adaptive Fine-graining for Text-to-SQL Skeleton Prediction](260510_LEAF_SQL_Level_Wise_Exploration_Adaptive_Fine_Graining_Skeleton_Prediction.md) · 260510
- **peer** [DecoSearch: Complexity-Aware Routing and Plan-Level Repair for Text-to-SQL](260616_Paper_DecoSearch_Complexity_Aware_Routing_And_Plan_Level_Repair_For_Text_To_SQL.md) · 260616

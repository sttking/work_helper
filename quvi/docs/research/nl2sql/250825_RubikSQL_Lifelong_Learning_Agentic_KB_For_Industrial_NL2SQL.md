# RubikSQL: Lifelong Learning Agentic Knowledge Base as an Industrial NL2SQL System

**Source** arXiv · 2025-08-25 · [original](https://arxiv.org/abs/2508.17590) · Zui Chen, Han Li (Cornell), Xinhao Zhang, Xiaoyu Chen, Chunyin Dong, Yifeng Wang, Xin Cai, Su Zhang, Ziqi Li, Chi Ding, Jinxu Li, Shuai Wang, Dousheng Zhao, Sanhai Gao, Guangyi Liu (Huawei Shanghai)
**Difficulty** L4 · **Verdict** CORE

## Abstract

Enterprise NL2SQL faces fundamentally different challenges from academic benchmarks — domain-specific terminology, implicit user intent, and continuously changing knowledge. **Where [CHESS(240527)](240527_CHESS_Contextual_Harnessing_Efficient_SQL_Synthesis.md) extended the [MAC-SQL(231218)](231218_MAC_SQL_Multi_Agent_Collaborative_Text_to_SQL.md) 3-agent pipeline to 4 agents with LSH entity retrieval over a context assembled fresh per query, this paper turns the NL-1 line from pipeline depth toward *persistent knowledge* — it keeps only 3 agents and moves the burden onto a KB that keeps growing across query batches.** **RubikSQL** is an industrial system that defines NL2SQL as a **lifelong learning** task and integrates **Unified Knowledge Format (UKF)**-based dynamic KB construction/maintenance + a 3-agent SQL generation pipeline. It accumulates the KB through DB profiling, information extraction, agent-based rule discovery, and CoT-enhanced SQL analysis, and optimizes accuracy-latency with TTS (Test-Time Scaling) + model cascading. BIRD mini-dev **77.31%** (n=8); introduces its own industrial benchmark **RubikBench**.

## Progression
- **prev** [CHESS: Contextual Harnessing for Efficient SQL Synthesis](240527_CHESS_Contextual_Harnessing_Efficient_SQL_Synthesis.md) · 240527 — NL-1 Order2->3: RubikSQL Abstract+diff row - static per-query retrieval -> persistent UKF KB
- **prev** [MAC-SQL: A Multi-Agent Collaborative Framework for Text-to-SQL](231218_MAC_SQL_Multi_Agent_Collaborative_Text_to_SQL.md) · 231218 — NL-1 Order1->3: same 3-agent silhouette, knowledge moved into a persistent KB
- **prev** [CHASE-SQL: Multi-Path Reasoning and Preference Optimized Candidate Selection in Text-to-SQL](241002_CHASE_SQL_Multi_Path_Reasoning_Preference_Selection.md) · 241002
- **prev** [XiYan-SQL: A Novel Multi-Generator Framework for Text-to-SQL](250707_XiYan_SQL_Multi_Generator_Framework.md) · 250707
- **next** [ORANGE: Online Reflection and Generation with Domain Knowledge for Text-to-SQL](251102_ORANGE_Online_Reflection_And_Generation_With_Domain_Knowledge.md) · 251102
- **next** [Semantic Caching: Intent-Driven Context Engineering for NL2Code](260116_Semantic_Caching_Intent_Driven_Context_NL2Code.md) · 260116
- **next** [BAR-SQL: Boundary-Aware NL2SQL](260115_BAR_SQL_Boundary_Aware_NL2SQL.md) · 260115
- **next** [AgentSM: Semantic Memory for Agentic Text-to-SQL](260122_AgentSM_Semantic_Memory_for_Agentic_Text_to_SQL.md) · 260122
- **next** [Arming Data Agents with Tribal Knowledge](260213_Arming_Data_Agents_With_Tribal_Knowledge.md) · 260213
- **next** [Both Ends Count! Just How Good are LLM Agents at "Text-to-Big SQL"?](260225_Both_Ends_Count_Text_to_Big_SQL.md) · 260225
- **next** [SQL-of-Thought: Multi-agentic Text-to-SQL with Guided Error Correction](250830_SQL_of_Thought_Multi_agentic_Text_to_SQL.md) · 250830 — NL-1 Order3->4 (5 days apart, opposite levers): persistent KB vs pipeline depth + error taxonomy
- **see also** [Learning While Acting: A Skill-Enhanced Test-Time Co-Evolution Framework for Online Lifelong Learning Agents](../model_training/260603_LifeSkill_Skill_Enhanced_Test_Time_Co_Evolution_Online_Lifelong_Learning.md) · 260603 · [CSC-SQL: Corrective Self-Consistency in Text-to-SQL via RL](250513_CSC_SQL_Corrective_Self_Consistency_Via_RL.md) · 250513

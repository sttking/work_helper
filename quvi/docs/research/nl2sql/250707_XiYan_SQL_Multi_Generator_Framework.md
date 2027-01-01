# XiYan-SQL: A Novel Multi-Generator Framework for Text-to-SQL

**Source** arXiv · 2025-07-07 · [original](https://arxiv.org/abs/2507.04701) · Yifu Liu, Yin Zhu, Yingqi Gao, Zhiling Luo, Xiaoxia Li, Xiaorong Shi, Yuntao Hong, Jinyang Gao, Yu Li, Bolin Ding, Jingren Zhou (Alibaba Cloud)
**Difficulty** L2 · **Verdict** CORE

## Abstract

Single-model / single-pass Text-to-SQL has limited coverage of diverse query patterns.
**Where [Alpha-SQL (250224)](250224_Alpha_SQL_Zero_Shot_Text_to_SQL_Using_MCTS.md) zero-shot-expanded a single model's search space with MCTS, XiYan-SQL secures candidate diversity with a 5-generator ensemble and picks the optimal query with a selection model, achieving BIRD test 75.63% SOTA.**
**XiYan-SQL** is a 3-stage framework — Schema Filter + a 5-way Multi-Generator ensemble + Selection Model — that generates diverse, high-quality SQL candidates and then selects the optimal query. Multi-task fine-tuning differentiates each generator's specialization, and execution-result-based candidate reorganization raises selection accuracy. It reaches SOTA on both benchmarks: BIRD test **75.63%** and Spider test **89.65%**.

## Progression
- **prev** [Is Long Context All You Need? Leveraging LLM's Extended Context for NL2SQL](250121_Is_Long_Context_All_You_Need_NL2SQL.md) · 250121
- **prev** [Alpha-SQL: Zero-Shot Text-to-SQL using Monte Carlo Tree Search](250224_Alpha_SQL_Zero_Shot_Text_to_SQL_Using_MCTS.md) · 250224
- **prev** [CHASE-SQL: Multi-Path Reasoning and Preference Optimized Candidate Selection in Text-to-SQL](241002_CHASE_SQL_Multi_Path_Reasoning_Preference_Selection.md) · 241002 — NL-8: 3 prompting strategies + DPO pairwise selection -> 5 specialized generators x 2 schemas + fine-tuned selector, BIRD 74.79 -> 75.63
- **next** [Agentar-Scale-SQL: Orchestrated Test-Time Scaling for Text-to-SQL](250929_Agentar_Scale_SQL_Orchestrated_Test_Time_Scaling.md) · 250929
- **next** [RubikSQL: Lifelong Learning Agentic KB as an Industrial NL2SQL System](250825_RubikSQL_Lifelong_Learning_Agentic_KB_For_Industrial_NL2SQL.md) · 250825
- **next** [Memo-SQL: Structured Decomposition and Experience-Driven Self-Correction for Training-Free NL2SQL](260115_Memo_SQL_Structured_Decomposition_And_Experience_Driven_Self_Correction.md) · 260115 — Memo-SQL training-free 9 candidates vs XiYan 10 candidates + learned selection model
- **next** [SQL-of-Thought: Multi-agentic Text-to-SQL with Guided Error Correction](250830_SQL_of_Thought_Multi_agentic_Text_to_SQL.md) · 250830 — parallel multi-generator ensemble vs 6-agent sequential pipeline
- **next** [MARS-SQL: Multi-Agent RL Framework for Text-to-SQL](251102_MARS_SQL_Multi_Agent_RL_Framework.md) · 251102 — MARS-SQL differentiation table: ensemble diversity vs 3-agent role division, on par on Spider-test
- **next** [IESR: Efficient MCTS-Based Modular Reasoning for Text-to-SQL](260205_IESR_Efficient_MCTS_Based_Modular_Reasoning.md) · 260205 — IESR differentiation table: 5-generator ensemble vs MCTS structural search-space expansion

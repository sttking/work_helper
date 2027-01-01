# IESR: Efficient MCTS-Based Modular Reasoning for Text-to-SQL with Large Language Models

**Source** arXiv · 2026-02-05 · [original](https://arxiv.org/abs/2602.05385) · Tao Liu, Jiafan Lu, Bohan Yu, Pengcheng Wu, Liu Haixin, Guoyu Xu, Li Xiangheng, Lixiao Li, Jiaming Hou, Zhao Shijun, Xinglin Lyu, Kunli Zhang, Yuxiang Jia, Hongyin Zan
**Difficulty** L2 · **Verdict** CORE

## Abstract

Existing Text-to-SQL methods rely on direct prompting or fine-tuning and show limitations on complex queries that require mathematical/logical reasoning. **[Alpha-SQL (250224)](250224_Alpha_SQL_Zero_Shot_Text_to_SQL_Using_MCTS.md) achieved BIRD 69.7% zero-shot SOTA via MCTS-based SQL-composition exploration, but on benchmarks requiring mathematical/physical reasoning its MCTS action space was insufficiently specialized.** **IESR** (Information Extraction and Structured Reasoning) is a 3-stage modular framework that integrates LLM-driven **core information understanding and schema linking**, **MCTS-based Chain-of-Thought reasoning**, and **trajectory consistency verification + majority voting**. Without fine-tuning, using a lightweight model (7B), it achieves **LogicCat 24.28%** and **Archer 37.28%** EX on benchmarks requiring mathematical/physical reasoning, surpassing the prior SOTA by +1.72% and +1.74% respectively.

## Progression
- **prev** [SteinerSQL: Graph-Guided Mathematical Reasoning for Text-to-SQL Generation](250923_SteinerSQL_Graph_Guided_Mathematical_Reasoning.md) · 250923
- **prev** [Alpha-SQL: Zero-Shot Text-to-SQL using Monte Carlo Tree Search](250224_Alpha_SQL_Zero_Shot_Text_to_SQL_Using_MCTS.md) · 250224
- **prev** [LinkAlign: Scalable Schema Linking for Real-World Large-Scale Multi-Database Text-to-SQL](250324_LinkAlign_Scalable_Schema_Linking_Real_World_Large_Scale_Multi_Database.md) · 250324
- **prev** [Agentar-Scale-SQL: Orchestrated Test-Time Scaling for Text-to-SQL](250929_Agentar_Scale_SQL_Orchestrated_Test_Time_Scaling.md) · 250929 — cheaper test-time scaling: MCTS + majority voting without the 3-dimension orchestration cost
- **prev** [XiYan-SQL: A Novel Multi-Generator Framework for Text-to-SQL](250707_XiYan_SQL_Multi_Generator_Framework.md) · 250707 — IESR differentiation table: 5-generator ensemble vs MCTS structural search-space expansion
- **next** [From Test-Time Scaling to Reusable Memory: Measuring Crystallization in Text-to-SQL](260807_Paper_From_Test_Time_Scaling_To_Reusable_Memory_Measuring_Crystallization_In_Text_To_SQL.md) · 260807

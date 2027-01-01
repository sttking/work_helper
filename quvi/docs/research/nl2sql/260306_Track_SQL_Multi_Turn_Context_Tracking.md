# Track-SQL: Enhancing Generative Language Models with Dual-Extractive Modules for Schema and Context Tracking in Multi-turn Text-to-SQL

**Source** arXiv · 2026-03-06 · [original](https://arxiv.org/abs/2603.05996) · Bingfeng Chen, Shaobin Shi, Yongqi Luo, Boyan Xu\*, Ruichu Cai, Zhifeng Hao — **Guangdong University of Technology** (School of Computer Science), with **Guangdong Laboratory of AI and Digital Economy (SZ)**, **Peng Cheng Laboratory**, and Shantou University
**Difficulty** L2 · **Verdict** CORE

## Abstract

Generative language models perform well on single-turn Text-to-SQL, but when extended to multi-turn Text-to-SQL they show limitations in handling the **complexity of context information** and **dynamic schema linking**. This paper proposes the Track-SQL framework, which augments generative models with **dual-extractive modules** that track schema and context changes across multi-turn interactions. Through the dual structure of a Semantic-enhanced Schema Extractor and a Schema-aware Context Extractor, it achieves SOTA on the SParC and CoSQL datasets, improving multi-turn (IM-EX, interaction-level execution accuracy) by 7.1% and 9.55% respectively. The core idea is to establish schema-context associations *before* generation rather than *during* generation, thereby lowering the complexity of schema linking.

## Progression
- **prev** [A Multi-agent Text2SQL Framework using SLMs and Execution Feedback (MATS)](251221_Multi_agent_Text2SQL_Framework_using_SLMs_and_Execution_Feedback.md) · 251221
- **prev** [SQL-Trail: Multi-Turn RL with Interleaved Feedback for Text-to-SQL](260125_SQL_Trail_Multi_Turn_RL_with_Interleaved_Feedback_for_Text_to_SQL.md) · 260125
- **next** [Rose-SQL: Role-State Evolution Guided Structured Reasoning for Multi-Turn Text-to-SQL](260505_Rose_SQL_Role_State_Evolution_Guided_Structured_Reasoning_Multi_Turn_Text_to_SQL.md) · 260505

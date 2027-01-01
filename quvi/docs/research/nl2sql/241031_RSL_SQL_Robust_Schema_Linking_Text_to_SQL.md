# RSL-SQL: Robust Schema Linking in Text-to-SQL Generation

**Source** arXiv · 2024-10-31 · [original](https://arxiv.org/abs/2411.00073) · Zhenbiao Cao, Yuanlei Zheng, Xiaojin Zhang, Wei Chen (corresponding), Xiang Bai — **Huazhong University of Science and Technology (HUST)**; Zhihao Fan — **Alibaba Inc.**
**Difficulty** L2 · **Verdict** CORE

## Abstract

**In response to [Distillery (240814)](240814_Distillery_Death_of_Schema_Linking.md)'s debate over skipping schema linking and [E-SQL (240925)](240925_E_SQL_Direct_Schema_Linking_Question_Enrichment.md)'s question-enrichment approach,** a framework that integrates four techniques to improve the robustness of schema linking in Text-to-SQL. It combines **bidirectional schema linking** (forward: question→schema, backward: schema→question), contextual information augmentation, a binary selection strategy, and multi-turn self-correction. Maintaining 94% strict recall while reducing input columns by 83%, it achieves GPT-4o-based **BIRD dev 67.21%** and **Spider test 87.9%** EX.

The paper's actual framing is risk-hedging, not linking-maximization: schema linking is treated as a bet that can *lose* — pruning risks "omission of necessary elements and disruption of database structural integrity" — so the framework generates SQL **both ways** (full schema and simplified schema) and votes, rather than committing to the pruned schema. A secondary headline is cost: with the much cheaper DeepSeek and the same prompts, RSL-SQL still beats a series of GPT-4-based systems.

## Progression
- **prev** [DBCopilot: Scaling Natural Language Querying to Massive Databases](231206_DBCopilot_Scaling_Natural_Language_Querying_Massive_Databases.md) · 231206
- **prev** [The Death of Schema Linking? Text-to-SQL in the Age of Well-Reasoned Language Models (Distillery)](240814_Distillery_Death_of_Schema_Linking.md) · 240814
- **prev** [E-SQL: Direct Schema Linking via Question Enrichment in Text-to-SQL](240925_E_SQL_Direct_Schema_Linking_Question_Enrichment.md) · 240925
- **prev** [SQL-to-Schema Enhances Schema Linking in Text-to-SQL](240515_SQL_to_Schema_Enhances_Schema_Linking_Text_to_SQL.md) · 240515 — NL-9 contrast: RSL-SQL's bidirectional linking module vs SQL-to-Schema's SQL-generation-as-linking (single model)
- **next** [ZAS-SQL: Distilling Rules from Failures for Zero-Shot Text-to-SQL](260606_Paper_ZAS_SQL_Distilling_Rules_From_Failures_For_Zero_Shot_Text_To_SQL.md) · 260606 — Coordinates against 2024's few-shot 87.9% — the value of a zero-shot regime on a saturated benchmark
- **next** [Schema-R1: A Reasoning Training Approach for Schema Linking](250613_Schema_R1_Reasoning_Training_For_Schema_Linking.md) · 250613
- **next** [EvoSchema: Towards Text-to-SQL Robustness Against Schema Evolution](260311_EvoSchema_Text_to_SQL_Robustness_Against_Schema_Evolution.md) · 260311
- **next** [SteinerSQL: Graph-Guided Mathematical Reasoning for Text-to-SQL Generation](250923_SteinerSQL_Graph_Guided_Mathematical_Reasoning.md) · 250923 — NL-9: bidirectional recall-maximizing linking -> connectivity/minimum-cost-tree reframing (curator progression sentence)
- **next** [LinkAlign: Scalable Schema Linking for Real-World Large-Scale Multi-Database Text-to-SQL](250324_LinkAlign_Scalable_Schema_Linking_Real_World_Large_Scale_Multi_Database.md) · 250324 — adds a DB-selection stage above RSL-SQL's within-one-DB bidirectional item linking (Abstract + differentiation row)
- **next** [Alpha-SQL: Zero-Shot Text-to-SQL using Monte Carlo Tree Search](250224_Alpha_SQL_Zero_Shot_Text_to_SQL_Using_MCTS.md) · 250224 — the zero-shot record Alpha-SQL takes: RSL-SQL GPT-4o BIRD dev 67.2 -> Alpha-SQL 69.7 (+2.5pp), gain from test-time search not schema linking
- **peer** [CHS-SQL: A Text-to-SQL approach based on Confidence-Guided Heuristic Search Schema Linking process](260617_Paper_CHS_SQL_Confidence_Guided_Heuristic_Search_Schema_Linking.md) · 260617

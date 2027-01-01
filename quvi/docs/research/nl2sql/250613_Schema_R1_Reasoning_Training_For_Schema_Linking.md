# Schema-R1: A Reasoning Training Approach for Schema Linking in Text-to-SQL Task

**Source** arXiv · 2025-06-13 · [original](https://arxiv.org/abs/2506.11986) · Wuzhenghong Wen, Su Pan, Yuwei Sun
**Difficulty** L2 · **Verdict** CORE

## Abstract
Schema linking is a core step of the Text-to-SQL task, requiring accurate prediction of the tables and columns needed from a natural-language question.
**[RSL-SQL (241031)](241031_RSL_SQL_Robust_Schema_Linking_Text_to_SQL.md) achieved 94% recall with bidirectional-linking-based prompting, but Schema-R1 trains the reasoning ability itself with RL, overcoming the limits of rote-learning the gold schema and raising filter accuracy by 10%.**
Existing fine-tuning approaches rely on a **rote-learning paradigm of memorizing the gold schema**, and over-optimizing to ground truth damages reasoning ability. Schema-R1 proposes a 3-stage approach that strengthens the reasoning ability of schema linking through **reinforcement learning (RL)**: (1) generating high-quality reasoning samples, (2) SFT initialization, (3) rule-based RL training. It achieves a **10% improvement** in filter accuracy over existing methods.

## Progression
- **prev** [RSL-SQL: Robust Schema Linking in Text-to-SQL Generation](241031_RSL_SQL_Robust_Schema_Linking_Text_to_SQL.md) · 241031
- **prev** [Alpha-SQL: Zero-Shot Text-to-SQL using Monte Carlo Tree Search](250224_Alpha_SQL_Zero_Shot_Text_to_SQL_Using_MCTS.md) · 250224
- **prev** [Reasoning-SQL: RL with SQL Tailored Partial Rewards](250329_Reasoning_SQL_RL_With_Partial_Rewards.md) · 250329
- **prev** [The Death of Schema Linking? Text-to-SQL in the Age of Well-Reasoned Language Models (Distillery)](240814_Distillery_Death_of_Schema_Linking.md) · 240814 — NL-9: answers the drop-schema-linking provocation by training the filter's reasoning rather than removing the stage
- **prev** [E-SQL: Direct Schema Linking via Question Enrichment in Text-to-SQL](240925_E_SQL_Direct_Schema_Linking_Question_Enrichment.md) · 240925 — NL-9 BIRD schema-linking metric chain: question enrichment replacing filtering vs RL-trained filter accuracy
- **next** [AutoLink: Autonomous Schema Exploration for Scalable Schema Linking](251121_AutoLink_Autonomous_Schema_Exploration_For_Scalable_Schema_Linking.md) · 251121
- **next** [DIVER: Robust Text-to-SQL with Dynamic Interactive Value Linking and Evidence Reasoning](260212_DIVER_Robust_Text_to_SQL_With_Dynamic_Value_Linking.md) · 260212
- **next** [CORE-T: Coherent Retrieval of Tables for Text-to-SQL](260119_CORE_T_Coherent_Retrieval_Of_Tables.md) · 260119
- **next** [EvoSchema: Towards Text-to-SQL Robustness Against Schema Evolution](260311_EvoSchema_Text_to_SQL_Robustness_Against_Schema_Evolution.md) · 260311
- **next** [SteinerSQL: Graph-Guided Mathematical Reasoning for Text-to-SQL Generation](250923_SteinerSQL_Graph_Guided_Mathematical_Reasoning.md) · 250923 — NL-9: learned reasoning score for subset selection -> graph-optimization objective with formal guarantee
- **rival** [ACE-SQL: Adaptive Co-Optimization via Empirical Credit Assignment for Text-to-SQL](260604_Paper_ACE_SQL_Adaptive_Co_Optimization_Empirical_Credit_Assignment_Text_To_SQL.md) · 260604 — gold-anchored vs execution-derived retrieval target: Schema-R1's GRPO reward is measured against gold table/column sets; ACE-SQL measures that target as wrong (19-42% of correct SQL is non-gold) and back-computes it from correct rollouts
- **peer** [CHS-SQL: A Text-to-SQL approach based on Confidence-Guided Heuristic Search Schema Linking process](260617_Paper_CHS_SQL_Confidence_Guided_Heuristic_Search_Schema_Linking.md) · 260617

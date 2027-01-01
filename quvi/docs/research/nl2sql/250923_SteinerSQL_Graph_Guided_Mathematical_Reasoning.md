# SteinerSQL: Graph-Guided Mathematical Reasoning for Text-to-SQL Generation

**Source** EMNLP 2025 MathNLP · 2025-09-23 · [original](https://arxiv.org/abs/2509.19623) · Xutao Mao (**Vanderbilt University**), Tao Liu, Hongying Zan (**Zhengzhou University**)
**Difficulty** L3 · **Verdict** CORE

## Abstract

Addresses the problem of LLMs showing limited mathematical reasoning on complex Text-to-SQL tasks. **Where the schema-linking line had treated table selection as a *filtering/recall* problem — [RSL-SQL (241031)](241031_RSL_SQL_Robust_Schema_Linking_Text_to_SQL.md)'s bidirectional linking maximizing recall, [Schema-R1 (250613)](250613_Schema_R1_Reasoning_Training_For_Schema_Linking.md) training a reasoning model to pick the right subset — SteinerSQL reframes it as a *connectivity* problem: not "which tables are relevant" but "what is the minimum-cost tree that connects them", turning schema linking into a graph-optimization objective with a formal guarantee rather than a learned score.** By applying **Steiner Tree optimization** to schema navigation, it reframes SQL generation as a graph-search problem. The pipeline has three stages: (1) mathematical decomposition to identify the required tables (terminals), (2) building an optimal reasoning scaffold via the **Steiner Tree Problem**, and (3) ensuring correctness through multi-level validation. With Gemini-2.5-Pro it achieves **36.10%** Execution Accuracy on LogicCat and **40.04%** on Spider 2.0-Lite.

## Progression
- **prev** [Alpha-SQL: Zero-Shot Text-to-SQL using Monte Carlo Tree Search](250224_Alpha_SQL_Zero_Shot_Text_to_SQL_Using_MCTS.md) · 250224 — search-space relocation: MCTS over SQL syntax -> Steiner Tree over schema graph
- **prev** [CHESS: Contextual Harnessing for Efficient SQL Synthesis](240527_CHESS_Contextual_Harnessing_Efficient_SQL_Synthesis.md) · 240527 — table selection: LSH entity retrieval (no optimality guarantee) -> graph-theoretic optimal JOIN path
- **prev** [DIN-SQL: Decomposed In-Context Learning of Text-to-SQL with Self-Correction](230421_DIN_SQL_Decomposed_In_Context_Learning_Text_to_SQL.md) · 230421 — decomposition lineage: heuristic table selection -> mathematical decomposition + formally optimal table linkage
- **prev** [RSL-SQL: Robust Schema Linking in Text-to-SQL Generation](241031_RSL_SQL_Robust_Schema_Linking_Text_to_SQL.md) · 241031 — NL-9: bidirectional recall-maximizing linking -> connectivity/minimum-cost-tree reframing (curator progression sentence)
- **prev** [Schema-R1: A Reasoning Training Approach for Schema Linking](250613_Schema_R1_Reasoning_Training_For_Schema_Linking.md) · 250613 — NL-9: learned reasoning score for subset selection -> graph-optimization objective with formal guarantee
- **prev** [PaVeRL-SQL: Partial-Match Rewards and Verbal RL for Text-to-SQL](250907_PaVeRL_SQL_Partial_Match_Rewards_Verbal_RL.md) · 250907 — Spider 2.0-Lite benchmark chain: 37.0 (Verbal RL sampling) -> 40.04 (schema-connectivity, no RL/sampling)
- **prev** [LinkAlign: Scalable Schema Linking for Real-World Large-Scale Multi-Database Text-to-SQL](250324_LinkAlign_Scalable_Schema_Linking_Real_World_Large_Scale_Multi_Database.md) · 250324 — Spider 2.0-Lite chain 33.09 -> 40.04; connectivity lever vs retrieval-scope lever
- **next** [IESR: Efficient MCTS-Based Modular Reasoning for Text-to-SQL](260205_IESR_Efficient_MCTS_Based_Modular_Reasoning.md) · 260205
- **next** [Beyond Static Pipelines: Learning Dynamic Workflows for Text-to-SQL (SquRL)](260217_Beyond_Static_Pipelines_SquRL.md) · 260217
- **next** [AgentSM: Semantic Memory for Agentic Text-to-SQL](260122_AgentSM_Semantic_Memory_for_Agentic_Text_to_SQL.md) · 260122 — Spider 2.0-Lite chain: 40.04 -> 44.8 via trajectory semantic memory (complementary axis to schema connectivity)
- **next** [APEX-SQL: Agentic Exploration for Text-to-SQL](260211_APEX_SQL_Agentic_Exploration_For_Text_to_SQL.md) · 260211 — Spider 2.0 chain: schema-connectivity fix -> hypothesis-verification active exploration 51.01
- **peer** [GRAFT: Graph-Matched Retrieval and Fusion of Tables in Data Lakes](260714_Paper_GRAFT_Graph_Matched_Retrieval_And_Fusion_Of_Tables_In_Data_Lakes.md) · 260714

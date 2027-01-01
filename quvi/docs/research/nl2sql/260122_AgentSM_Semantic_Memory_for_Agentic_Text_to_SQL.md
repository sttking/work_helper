# AgentSM: Semantic Memory for Agentic Text-to-SQL

**Source** arXiv · 2026-01-22 · [original](https://arxiv.org/abs/2601.15709) · Asim Biswal (**UC Berkeley** + AWS), Chuan Lei (**Oracle**), Xiao Qin (**Snowflake**), Aodong Li, Balakrishnan Narayanaswamy, Tim Kraska (**Amazon Web Services**)
**Difficulty** L3 · **Verdict** CORE

## Abstract

LLM-based Text-to-SQL shows strong results on the BIRD/Spider benchmarks, but it is hard to scale to large enterprise environments (complex schemas, diverse SQL dialects, costly multi-step reasoning). **[RoboPhD (260103)](260103_RoboPhD_Self_Improving_Text_to_SQL_Through_Autonomous_Agent_Evolution.md) demonstrated an approach that optimizes prompts/tools via autonomous AI evolution, but a mechanism to structure and reuse past execution experience was left unexplored.** Existing agent approaches suffer from problems such as repeated DB interaction, inconsistent output, and failure to generate valid answers. **AgentSM** (Agent Semantic Memory) builds an **interpretable semantic memory** that captures prior execution traces as structured programs to directly guide future reasoning. On Spider 2.0 Lite it achieves a **25% reduction** in token usage, a **35% shorter** trajectory length, and SOTA **44.8%** accuracy.

## Progression
- **prev** [AutoLink: Autonomous Schema Exploration for Scalable Schema Linking](251121_AutoLink_Autonomous_Schema_Exploration_For_Scalable_Schema_Linking.md) · 251121
- **prev** [RoboPhD: Self-Improving Text-to-SQL Through Autonomous Agent Evolution](260103_RoboPhD_Self_Improving_Text_to_SQL_Through_Autonomous_Agent_Evolution.md) · 260103
- **prev** [SteinerSQL: Graph-Guided Mathematical Reasoning for Text-to-SQL Generation](250923_SteinerSQL_Graph_Guided_Mathematical_Reasoning.md) · 250923 — Spider 2.0-Lite chain: 40.04 -> 44.8 via trajectory semantic memory (complementary axis to schema connectivity)
- **prev** [RubikSQL: Lifelong Learning Agentic KB as an Industrial NL2SQL System](250825_RubikSQL_Lifelong_Learning_Agentic_KB_For_Industrial_NL2SQL.md) · 250825
- **prev** [LinkAlign: Scalable Schema Linking for Real-World Large-Scale Multi-Database Text-to-SQL](250324_LinkAlign_Scalable_Schema_Linking_Real_World_Large_Scale_Multi_Database.md) · 250324 — Spider 2.0-Lite chain 33.09 -> 44.8; experience reuse as orthogonal lever
- **prev** [CHESS: Contextual Harnessing for Efficient SQL Synthesis](240527_CHESS_Contextual_Harnessing_Efficient_SQL_Synthesis.md) · 240527
- **next** [Arming Data Agents with Tribal Knowledge](260213_Arming_Data_Agents_With_Tribal_Knowledge.md) · 260213
- **next** [From Test-Time Scaling to Reusable Memory: Measuring Crystallization in Text-to-SQL](260807_Paper_From_Test_Time_Scaling_To_Reusable_Memory_Measuring_Crystallization_In_Text_To_SQL.md) · 260807 — AgentSM builds trajectory-based semantic memory; this measures which memory choice produces the win
- **peer** [Bootstrapping Semantic Layer from Execution for Text-to-SQL](260604_Bootstrapping_Semantic_Layer_From_Execution_For_Text_To_SQL.md) · 260604 · [TAHOE: Text-to-SQL with Automated Hint Optimization from Experience](260610_Paper_TAHOE_Text_To_SQL_With_Automated_Hint_Optimization_From_Experience.md) · 260610
- **see also** [Multi-Agent Transactive Memory](../context_memory/260618_Paper_Multi_Agent_Transactive_Memory.md) · 260618 · [IndicDB -- Benchmarking Multilingual Text-to-SQL Capabilities in Indian Languages](260415_IndicDB_Benchmarking_Multilingual_Text_to_SQL_Indian_Languages.md) · 260415

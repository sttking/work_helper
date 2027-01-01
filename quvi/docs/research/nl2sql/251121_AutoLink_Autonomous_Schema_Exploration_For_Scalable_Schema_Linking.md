# AutoLink: Autonomous Schema Exploration and Expansion for Scalable Schema Linking in Text-to-SQL at Scale

**Source** arXiv · 2025-11-21 · [original](https://arxiv.org/abs/2511.17190) · Ziyang Wang, Yuanlei Zheng, Zhenbiao Cao, Xiaojin Zhang, Zhongyu Wei, Pei Fu, Zhenbo Luo, Wei Chen, Xiang Bai
**Difficulty** L2 · **Verdict** CORE

## Abstract
In industrial-scale Text-to-SQL systems, feeding the entire database schema to the LLM is impractical due to context-window limits and irrelevant-noise problems. **[Schema-R1(250613)](250613_Schema_R1_Reasoning_Training_For_Schema_Linking.md) strengthened the reasoning ability of schema linking with an RL-based approach, but its scalability on large schemas (3000+ columns) was not validated.** AutoLink proposes an autonomous agent framework that redefines **schema linking as an iterative, agent-driven exploration process**. Instead of feeding the whole schema at once, the agent dynamically identifies and expands the schema components it needs. It achieves 97.4% schema linking recall on Bird-Dev (vs 93.3% for the best baseline) and 91.2% on Spider 2.0-Lite (vs 64.0%), at **roughly half the tokens**, and stays near 90% recall on schemas beyond 3,000 columns where baselines fall below 40%. ⚠️ **Those recall gains do not carry through to execution accuracy** — Bird-Dev EX 68.71% vs CHESS 68.31% (+0.40pp), and on Spider 2.0-Lite AutoLink's 34.92% trails ReFoRCE's 37.84%.

## Progression
- **prev** [DBCopilot: Scaling Natural Language Querying to Massive Databases](231206_DBCopilot_Scaling_Natural_Language_Querying_Massive_Databases.md) · 231206
- **prev** [Schema-R1: A Reasoning Training Approach for Schema Linking](250613_Schema_R1_Reasoning_Training_For_Schema_Linking.md) · 250613
- **prev** [The Death of Schema Linking? Text-to-SQL in the Age of Well-Reasoned Language Models (Distillery)](240814_Distillery_Death_of_Schema_Linking.md) · 240814 — AutoLink reaffirms schema linking is needed at 3000+ column scale, where Distillery's 'schema fits in context' premise breaks
- **next** [CORE-T: Coherent Retrieval of Tables for Text-to-SQL](260119_CORE_T_Coherent_Retrieval_Of_Tables.md) · 260119
- **next** [AgentSM: Semantic Memory for Agentic Text-to-SQL](260122_AgentSM_Semantic_Memory_for_Agentic_Text_to_SQL.md) · 260122
- **next** [APEX-SQL: Agentic Exploration for Text-to-SQL](260211_APEX_SQL_Agentic_Exploration_For_Text_to_SQL.md) · 260211
- **next** [DIVER: Robust Text-to-SQL with Dynamic Interactive Value Linking and Evidence Reasoning](260212_DIVER_Robust_Text_to_SQL_With_Dynamic_Value_Linking.md) · 260212
- **next** [EvoSchema: Towards Text-to-SQL Robustness Against Schema Evolution](260311_EvoSchema_Text_to_SQL_Robustness_Against_Schema_Evolution.md) · 260311
- **peer** [Database Context Compression for Text-to-SQL on Real-World Large Databases](260626_Paper_Database_Context_Compression_Text_To_SQL_Real_World_Large_Databases.md) · 260626

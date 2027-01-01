# Agentic NL2SQL to Reduce Computational Costs

**Source** arXiv · 2025-10-16 · [original](https://arxiv.org/abs/2510.14808) · Dominik Jehle, Lennart Purucker, Frank Hutter (University of Freiburg, Prior Labs, ELLIS Institute Tübingen)
**Difficulty** L2 · **Verdict** CORE

## Abstract

When performing NL2SQL over a large DB collection (Datalake), the conventional approach of putting all meta-information into the prompt causes token consumption to grow linearly, spiking costs. To address this, the paper proposes the **Datalake Agent**. Instead of the LLM receiving all schemas at once, it is an agent system that selectively requests only the needed information through an interactive loop. Evaluated on 23 DBs and 100 tasks, it **reduced token usage by up to 87%** while maintaining competitive performance.

## Progression
- **prev** [DBCopilot: Scaling Natural Language Querying to Massive Databases](231206_DBCopilot_Scaling_Natural_Language_Querying_Massive_Databases.md) · 231206
- **prev** [Blar-SQL: Faster, Stronger, Smaller NL2SQL](240104_Blar_SQL_Faster_Stronger_Smaller_NL2SQL.md) · 240104 — Blar-SQL differentiation table contrasts schema chunking with the later agent-based token-reduction approach
- **next** [Memo-SQL: Structured Decomposition and Experience-Driven Self-Correction for Training-Free NL2SQL](260115_Memo_SQL_Structured_Decomposition_And_Experience_Driven_Self_Correction.md) · 260115
- **next** [TableCache: Primary Foreign Key Guided KV Cache Precomputation for Low Latency Text-to-SQL](260113_TableCache_PK_FK_Guided_KV_Cache.md) · 260113
- **next** [Semantic Caching: Intent-Driven Context Engineering for NL2Code](260116_Semantic_Caching_Intent_Driven_Context_NL2Code.md) · 260116
- **next** [Iteration Without Elaboration: A Simple ReAct Architecture Suffices for Text-to-SQL Generation](260823_Paper_Iteration_Without_Elaboration_A_Simple_ReAct_Architecture_Suffices_For_Text_To_SQL_Generation.md) · 260823 — simple loop for cost; this claims architectural parity, not a cheaper wrapper
- **rival** [Is Long Context All You Need? Leveraging LLM's Extended Context for NL2SQL](250121_Is_Long_Context_All_You_Need_NL2SQL.md) · 250121 — opposite remedies to the same token-cost problem: maximal-context pole (399K tokens/request) vs agent-based 87% token reduction
- **see also** [Inference Economics of Enterprise Coding Agents: A Case Study of Cloud vs. On-Premise LLMs](../agent_engineering/260713_Paper_Inference_Economics_Of_Enterprise_Coding_Agents_A_Case_Study_Of_Cloud_Vs_On_Premise_LLMs.md) · 260713

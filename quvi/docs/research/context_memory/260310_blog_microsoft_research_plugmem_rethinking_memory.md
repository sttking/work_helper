# From Raw Interaction to Reusable Knowledge: Rethinking Memory for AI Agents

**Source** Microsoft Research · 2026-03-10 · [original](https://www.microsoft.com/en-us/research/blog/from-raw-interaction-to-reusable-knowledge-rethinking-memory-for-ai-agents/) · Ke Yang, Michel Galley, Chenglong Wang, Jianfeng Gao, Jiawei Han, ChengXiang Zhai (Microsoft Research, UIUC)
**Difficulty** L3 · **Verdict** CORE

## Summary
- PlugMem is a task-agnostic plugin memory: raw interactions become propositional knowledge (facts) and prescriptive knowledge (reusable skills) instead of stored trajectories.
- Those units form a knowledge-centric graph, retrieved by inferred task intent and distilled into task-ready guidance before it reaches the base agent's context.
- One unmodified module beats task-agnostic *and* task-specific baselines on three benchmarks on fewer memory tokens — the claim is information density, not size.

## Progression
[Universal LLM Memory Does Not Exist](251121_memory_isnt_one_thing.md) demonstrated the impossibility of universal memory and the need to distinguish semantic/working memory. This post goes beyond such typing and operational discussions of memory, introducing a structuring step that converts raw interactions into propositional/prescriptive knowledge, and proving across 3 benchmarks that **a single memory module can operate task-agnostically while still surpassing task-specific designs**. It also connects to [Diagnosing Retrieval vs. Utilization Bottlenecks in LLM Agent Memory](260302_Diagnosing_Retrieval_Vs_Utilization_Bottlenecks.md), which showed retrieval to be 4-6× more dominant than write: PlugMem takes the approach of maximizing information density at the retrieval stage via task-aligned routing and context distillation.

- **prev** [GraphRAG: From Local to Global with Graph-Based RAG](240424_GraphRAG_From_Local_To_Global.md) · 240424
- **prev** [Universal LLM Memory Does Not Exist](251121_memory_isnt_one_thing.md) · 251121
- **prev** [The Limit in the Loop](260204_Limit_In_The_Loop.md) · 260204
- **prev** [Diagnosing Retrieval vs. Utilization Bottlenecks in LLM Agent Memory](260302_Diagnosing_Retrieval_Vs_Utilization_Bottlenecks.md) · 260302
- **prev** [Beyond the Context Window: Cost-Performance Analysis of Fact-Based Memory vs. Long-Context LLMs](260305_Beyond_The_Context_Window_Cost_Performance_Analysis.md) · 260305
- **next** [Your harness, your memory](260411_blog_langchain_your_harness_your_memory.md) · 260411
- **next** [Engram: Memory by Weaviate](260421_blog_weaviate_engram_deep_dive_memory_architecture.md) · 260421
- **next** [Demand-Driven Context: A Methodology for Coherent Knowledge Bases Through Agent Failure](260505_Blog_Demand_Driven_Context_Coherent_Knowledge_Bases_Through_Agent_Failure.md) · 260505
- **next** [PREPING: Building Agent Memory without Tasks](260511_Paper_PREPING_Building_Agent_Memory_Without_Tasks.md) · 260511
- **next** [HAGE: Harnessing Agentic Memory via RL-Driven Weighted Graph Evolution](260511_Paper_HAGE_Harnessing_Agentic_Memory_RL_Driven_Weighted_Graph_Evolution.md) · 260511
- **peer** [Zep: A Temporal Knowledge Graph Architecture for Agent Memory](250120_Paper_Zep_Temporal_Knowledge_Graph_Architecture_Agent_Memory.md) · 250120 · [Memory and Continual Learning: Engram's Dan Biderman and Jessy Lin](260624_Blog_Memory_And_Continual_Learning_Engram_Dan_Biderman_Jessy_Lin.md) · 260624
- **see also** [SkillBrew: Multi-Objective Curation of Skill Banks for LLM Agents](../agent_engineering/260528_SkillBrew_Multi_Objective_Curation_Skill_Banks_LLM_Agents.md) · 260528

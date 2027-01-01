# Principled Context Engineering for RAG: Statistical Guarantees via Conformal Prediction

**Source** arXiv · 2025-11-22 · [original](https://arxiv.org/abs/2511.17908) · Debashish Chakraborty (Johns Hopkins University · HLTCOE), Eugene Yang, Daniel Khashabi, Dawn Lawrie, Kevin Duh (Johns Hopkins University)
**Difficulty** L3 · **Verdict** CORE

## Abstract

Addresses the critical limitation that LLM performance degrades when, in a RAG system, the context grows long or contains noise. It uses **conformal prediction** as a coverage-controlled filtering framework to remove irrelevant content while preserving the recall of relevant evidence. Crucially, it is a principled approach that provides a **statistical guarantee** instead of heuristic-based filtering. Experiments on the NeuCLIR and RAGTIME datasets achieve a **2-3x context reduction** while maintaining the target coverage level, and improve the factual-accuracy metric.

## Progression
- **prev** [GraphRAG: From Local to Global with Graph-Based RAG](240424_GraphRAG_From_Local_To_Global.md) · 240424
- **next** [PAACE: A Plan-Aware Automated Agent Context Engineering Framework](251218_PAACE_Plan_Aware_Automated_Agent_Context_Engineering.md) · 251218
- **next** [ARC: Active and Reflection-driven Context Management for Long-Horizon Agents](260112_ARC_Active_Reflection_Driven_Context_Management.md) · 260112
- **next** [Query-Aware Flow Diffusion for Graph-Based RAG with Retrieval Guarantees](260520_Paper_Query_Aware_Flow_Diffusion_Graph_RAG_Retrieval_Guarantees.md) · 260520
- **see also** [Tool-Schema Compression Enables Agentic RAG Under Constrained Context Budgets](260524_Paper_Tool_Schema_Compression_Enables_Agentic_RAG_Under_Constrained_Context_Budgets.md) · 260524

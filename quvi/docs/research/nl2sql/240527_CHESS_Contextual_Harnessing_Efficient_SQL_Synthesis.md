# CHESS: Contextual Harnessing for Efficient SQL Synthesis

**Source** arXiv · 2024-05-27 · [original](https://arxiv.org/abs/2405.16755) · Shayan Talaei¹, Mohammadreza Pourreza², Yu-Chen Chang¹, Azalia Mirhoseini¹\*, Amin Saberi¹\* (¹Stanford University · ²University of Alberta; \*equal senior authorship)
**Difficulty** L2 · **Verdict** CORE
> **Version note**: v1 (2024-05) described a **3-stage pipeline** (retrieval → adaptive schema pruning → generation) with *no* Unit Tester and no headline number in the abstract. The 4-agent framing, the Unit Tester, and the **71.10% BIRD test** headline appear only in the later revision (v3, 2024-11-25). All numbers below are v3.

## Abstract

**Extending the 3-agent paradigm of [MAC-SQL(231218)](231218_MAC_SQL_Multi_Agent_Collaborative_Text_to_SQL.md),** a multi-agent NL2SQL framework composed of 4 specialized agents (Information Retriever, Schema Selector, Candidate Generator, Unit Tester), each targeting one of four stated challenges: catalog/value size, reasoning over large schemas, functional validity, and NL ambiguity. **LSH-based entity retrieval** cuts value search from ~5 minutes → ~5 seconds versus naively computing edit distance over all unique DB values at query time, and the Unit Tester generates and verifies LLM-written NL unit tests at inference time.

The framework is **configurable to a deployment budget**, and the paper's three headline claims are separate — do not merge them:
1. **Industrial-scale schemas**: the Schema Selector raises accuracy by ~2% *and* uses **×5 fewer LLM tokens** on the 4,337-column synthetic schema.
2. **Privacy-preserving SOTA**: best among open-source-model methods (BIRD dev **61.5%**).
3. **High compute budget**: **71.10% BIRD test** — within 2% of the leading proprietary method (CHASE-SQL 73.00) while using **~83% fewer LLM calls**.

## Progression
- **prev** [StructGPT: A General Framework for Large Language Model to Reason over Structured Data](230509_StructGPT_General_Framework_LLM_Reason_Structured_Data.md) · 230516
- **prev** [MAC-SQL: A Multi-Agent Collaborative Framework for Text-to-SQL](231218_MAC_SQL_Multi_Agent_Collaborative_Text_to_SQL.md) · 231218 — NL-1: CHESS extends MAC-SQL's 3-agent paradigm to 4 agents + LSH entity retrieval + Unit Tester, BIRD test 59.59->71.10
- **prev** [DIN-SQL: Decomposed In-Context Learning of Text-to-SQL with Self-Correction](230421_DIN_SQL_Decomposed_In_Context_Learning_Text_to_SQL.md) · 230421 — CHESS differentiation: DIN-SQL's 4-module sequential decomposition vs CHESS's tool-based agent for large-scale DBs
- **next** [SQL-of-Thought: Multi-agentic Text-to-SQL with Guided Error Correction](250830_SQL_of_Thought_Multi_agentic_Text_to_SQL.md) · 250830
- **next** [SteinerSQL: Graph-Guided Mathematical Reasoning for Text-to-SQL Generation](250923_SteinerSQL_Graph_Guided_Mathematical_Reasoning.md) · 250923 — table selection: LSH entity retrieval (no optimality guarantee) -> graph-theoretic optimal JOIN path
- **next** [RubikSQL: Lifelong Learning Agentic KB as an Industrial NL2SQL System](250825_RubikSQL_Lifelong_Learning_Agentic_KB_For_Industrial_NL2SQL.md) · 250825 — NL-1 Order2->3: RubikSQL Abstract+diff row - static per-query retrieval -> persistent UKF KB
- **next** [AgentSM: Semantic Memory for Agentic Text-to-SQL](260122_AgentSM_Semantic_Memory_for_Agentic_Text_to_SQL.md) · 260122
- **rival** [Benchmarking Query Analysis in High Cardinality Situations](240315_Blog_Benchmarking_Query_Analysis_In_High_Cardinality_Situations.md) · 240315 — LSH entity retrieval feeding the prompt vs post-generation correction, with cost and latency priced

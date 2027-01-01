# Blar-SQL: Faster, Stronger, Smaller NL2SQL

**Source** arXiv · 2024-01-04 · [original](https://arxiv.org/abs/2401.02997) · José Manuel Domínguez, Benjamín Errazuriz, Patricio Daher (all **Blar SpA, Santiago, Chile**)
**Difficulty** L2 · **Verdict** CORE

## Abstract

A study that shows how task decomposition boosts the performance of small models in NL2SQL. It fine-tunes Llama-2 and Code Llama specialized respectively for schema linking and SQL generation, and introduces a **schema chunking** framework to handle large-scale schemas within a 4K-token constraint. It achieves competitive performance while being **135× smaller, 90× faster, and over 100× cheaper** than GPT-4. On BIRD dev it records 46.68% execution accuracy with the Non-Trusting + Chunking combination.

## Progression
- **prev** [Combining Small Language Models and Large Language Models for Zero-Shot NL2SQL](230615_ZeroNL2SQL_Combining_SLMs_And_LLMs_For_Zero_Shot_NL2SQL.md) · 230615
- **next** [DTS-SQL: Decomposed Text-to-SQL with Small Large Language Models](240202_DTS_SQL_Decomposed_Text_to_SQL_With_Small_LLMs.md) · 240202
- **next** [SLM-SQL: An Exploration of Small Language Models for Text-to-SQL](250730_SLM_SQL_Exploration_Small_Language_Models_Text_to_SQL.md) · 250730
- **next** [Agentic NL2SQL to Reduce Computational Costs](251016_Agentic_NL2SQL_to_Reduce_Computational_Costs.md) · 251016 — Blar-SQL differentiation table contrasts schema chunking with the later agent-based token-reduction approach

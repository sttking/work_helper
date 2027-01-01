# SQLNet: Generating Structured Queries From Natural Language Without Reinforcement Learning

**Source** arXiv · 2017-11-13 · [original](https://arxiv.org/abs/1711.04436) · Xiaojun Xu (**Shanghai Jiao Tong University**, work done as a visitor); Chang Liu, Dawn Song (UC Berkeley)
**Difficulty** L2 · **Verdict** CORE
- **Code**: https://github.com/xxj96/SQLNet

## Abstract

Existing sequence-to-sequence approaches for translating natural language into SQL queries are inherently vulnerable to the "order-matters" problem: the same SQL can have multiple equivalent serializations. Seq2SQL sidestepped this with reinforcement learning, but the improvement was limited. SQLNet proposes a sketch-based slot-filling paradigm that decomposes a SQL query into a sketch (template) and predicts each slot independently, fundamentally solving this problem. The key contributions are the **sketch's dependency graph** (each prediction sees only the prior predictions it depends on), a **sequence-to-set** model, and a **column attention** mechanism. The abstract's claim is a single range covering all metrics: SQLNet "can outperform the prior art by **9% to 13%** on the WikiSQL task."

## Progression
- **next** [A Comprehensive Exploration on WikiSQL with Table-Aware Word Contextualization (SQLOVA)](190204_SQLOVA_Table_Aware_Word_Contextualization.md) · 190204
- **next** [HydraNet: Attention-Based Access to Multiple Heterogeneous Encoders for Text-to-SQL](200811_HydraNet_Hybrid_Ranking_Network_Text_to_SQL.md) · 200811
- **next** [TypeSQL: Knowledge-based Type-Aware Neural Text-to-SQL Generation](180425_TypeSQL_Knowledge_Based_Type_Aware_Text_to_SQL.md) · 180425
- **next** [SyntaxSQLNet: Syntax Tree Networks for Complex and Cross-Domain Text-to-SQL Task](181005_SyntaxSQLNet_Syntax_Tree_Networks_Complex_Cross_Domain.md) · 181005

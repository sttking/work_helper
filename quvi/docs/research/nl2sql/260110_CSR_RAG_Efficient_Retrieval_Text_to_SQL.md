# CSR-RAG: An Efficient Retrieval System for Text-to-SQL on the Enterprise Scale

**Source** arXiv · 2026-01-10 · [original](https://arxiv.org/abs/2601.06564) · Rajpreet Singh (**Technical University of Munich**), Novak Boškov, Lawrence Drabeck, Manzoor A. Khan (**Nokia Bell Labs**), Aditya Gudal (Nokia) — so the "Enterprise" dataset is **Nokia's own internal database**, which is what gives the benchmark-divergence claim its weight
**Difficulty** L2 · **Verdict** CORE

## Abstract

Academic benchmarks (Spider, BIRD) assume a closed-book setting where the schema is given as input, but real enterprise environments make a **step that dynamically retrieves the relevant tables before SQL generation** essential on large-scale databases containing hundreds of tables. CSR-RAG is a hybrid retrieval system combining three RAG components — **Contextual, Structural, Relational** — to perform efficient table and column retrieval for Text-to-SQL on enterprise-scale databases. It demonstrates that existing academic benchmarks diverge substantially from the statistical characteristics of enterprise data (foreign-key median 3× higher, queries requiring 7+ tables about 25%), and achieves — verbatim — "**up to 40% precision and over 80% recall** while incurring a negligible average query generation latency of only **30ms**" on commodity hardware.

⚠️ Note the asymmetry the doc previously flattened: 40% precision is a **ceiling**, 80% recall is a **floor**.

## Progression
- **prev** [Text-to-SQL Benchmarks for Enterprise Realities: Under Massive Scopes, Complex Schemas and Scattered Knowledge](250917_Paper_Text_To_SQL_Benchmarks_Enterprise_Realities_DRAG.md) · 250917

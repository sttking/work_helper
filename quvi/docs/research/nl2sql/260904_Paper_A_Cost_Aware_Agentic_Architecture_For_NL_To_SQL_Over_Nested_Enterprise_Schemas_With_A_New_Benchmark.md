# A Cost-Aware Agentic Architecture for NL-to-SQL over Nested Enterprise Schemas, with a New Benchmark

**Source** arXiv preprint · 2026-09-04 · [original](https://arxiv.org/abs/2609.04641) · Yoga Sri Varshan Varadharajan, Ajay Yadav, Ritesh Goru, Prateek Chaudhury, Constantine Caramanis, Prateek Jain, Divyateja Pasupuleti, Sunil Kumar Pandey (University of Texas at Austin; DevRev)
**Difficulty** L3 · **Verdict** CORE

## Abstract

Academic text-to-SQL benchmarks have been climbing fast, but production enterprise schemas have a shape those benchmarks do not measure: graph-like, semi-structured, and deeply nested. The paper makes two paired contributions aimed at that gap. The first is the **DevRev NL2SQL benchmark**, 900 execution-verified queries whose schemas carry nested types and link-graph structure, together with the **Semantic Depth Score (SDS)**, a schema-agnostic rubric that grades the analytical reasoning depth a query demands rather than its surface SQL features. The second is a **cost-aware, single-generation agentic architecture** whose schema-selection, metadata-retrieval and error-repair components are designed around what nested enterprise schemas require, rather than around multi-candidate sampling. On the DevRev benchmark the system reaches **91.7% answer correctness, 54.6 percentage points above the next-best baseline**. On the public Spider 2.0 Snowflake set it is reported as competitive with leading systems while operating at a single-generation point, i.e. without the candidate fan-out most top entries spend. The abstract gives no Spider 2.0 number, so "competitive" is the authors' framing and unverified here.

## Progression
- **prev** [BEAVER: An Enterprise Benchmark for Text-to-SQL](240903_Paper_BEAVER_Enterprise_Benchmark_Text_To_SQL.md) · 240903 — enterprise benchmark line: BEAVER locates difficulty in real-warehouse retrieval scope, this in nested-type/link-graph schema shape
- **prev** [Text-to-SQL Benchmarks for Enterprise Realities: Under Massive Scopes, Complex Schemas and Scattered Knowledge](250917_Paper_Text_To_SQL_Benchmarks_Enterprise_Realities_DRAG.md) · 250917 — DRAG frames enterprise difficulty as dual retrieval; this relocates it to nested-schema depth (Semantic Depth Score)
- **peer** [Iteration Without Elaboration: A Simple ReAct Architecture Suffices for Text-to-SQL Generation](260823_Paper_Iteration_Without_Elaboration_A_Simple_ReAct_Architecture_Suffices_For_Text_To_SQL_Generation.md) · 260823

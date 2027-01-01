# Scaling Test-Time Compute in Search Mode

**Source** Weaviate · 2026-08-11 · [original](https://weaviate.io/blog/search-mode-effort) · Connor Shorten, Product Researcher (Weaviate)
**Difficulty** L3 · **Verdict** KEEP

## Summary

- Retrieval effort is exposed to the caller as a discrete per-request tier — medium, high, ultrahigh — that scales compute at two stages: query decomposition and reranking.
- Every tier beats the BM25+vector RRF hybrid baseline on all eight benchmarks, but the *gap between tiers* is conditional on query class, not uniform.
- Payoff tracks query complexity: BRIGHT Biology nDCG@10 goes 13.0→57.5 and OBLIQ Success@1 ~7×, while on IRPAPERS and WixQA medium already captures nearly all the available gain.

## Progression
This attaches to **CE-4** (RAG validity debate → agentic retrieval) at its retrieval-test-time-compute sub-cluster. The nearest prior is [3x Faster Search: Parallel Test-Time Scaling (Instructed-Retriever-1)](260604_Blog_3x_Faster_Search_Parallel_Test_Time_Scaling_Instructed_Retriever_1.md) (Databricks — parallelizes retrieval TTC to make it *cheaper* at a fixed budget). The claim-level delta is that the escalation decision is **externalized to the caller as a discrete tier** rather than learned or internally gated, and its payoff is **quantified per query class**. Neighbour saturation is dense (Databricks inbound 7) but the sub-spot is new: the referenced first Search Mode benchmarking post is unregistered, so this is the line's first effort-dial entry, and it is not demoted. Weaviate has 9 prior registered posts (Engram memory, tokenization, ingest, query profiling) on different theses, so this is not same-org repackaging.

- **prev** [PAGE-RAG: Evidence-Grounded Adaptive Graph Retrieval for Long-Document Question Answering](260721_Paper_PAGE_RAG_Evidence_Grounded_Adaptive_Graph_Retrieval_For_Long_Document_Question_Answering.md) · 260721
- **prev** [KGCaRe: Explainable Complex Conditional Question Answering using Automatic Knowledge Graph Construction and Context Retrieval with LLMs](../ontology/260810_Paper_KGCaRe_Explainable_Complex_Conditional_Question_Answering_With_Automatic_KG_Construction.md) · 260810
- **next** [The Laws of Context Allocation: Causal Measurement and Closed-Loop Orchestration in Generative Search](260824_Paper_The_Laws_Of_Context_Allocation_Causal_Measurement_And_Closed_Loop_Orchestration_In_Generative_Search.md) · 260824 — Laws of Context Allocation replaces caller-facing effort tiers with a causal-utility allocation controller
- **rival** [3x Faster Search: Parallel Test-Time Scaling with Instructed-Retriever-1](260604_Blog_3x_Faster_Search_Parallel_Test_Time_Scaling_Instructed_Retriever_1.md) · 260604 — Caller-facing effort tier vs parallelizing a fixed retrieval budget
- **rival** [Less can be More: Relieving RAG Bottlenecks via Evidence Frontloading and Pressure-Adaptive Budgeting](260825_Paper_Less_Can_Be_More_Relieving_RAG_Bottlenecks_Via_Evidence_Frontloading_And_Pressure_Adaptive_Budgeting.md) · 260825 — caller-set effort tiers vs. system-state-read budgeting

# Bridge the Last-Mile Gap to Semantic Analytics: Compiling Natural-Language Queries into Semantic Operator Pipelines

**Source** arXiv preprint · 2026-06-04 · [original](https://arxiv.org/abs/2606.04641) · Wenkai Dong, Ruyu Li, Yifan Wang (**University of Hawaii at Manoa**); Sairam Gurajada (**LinkedIn**)
**Difficulty** L3 · **Verdict** CORE
- **Code**: https://github.com/dongw-netize/NL2Pipe-Compiling-Natural-Language-Questions-into-Semantic-Operator-Pipelines
> **Provenance.** ⚠️ **Partial source.** `arxiv.org/html/2606.04641v1` renders only the abstract, the later part of §1, the efficiency section, the ablation, and the conclusion — the method sections and the main quality tables are missing, and several cross-references render as broken `LABEL:` markers. Baselines, datasets, backends, latency/cost and the full ablation **are** recoverable and are added below; **absolute per-method EM/F1 tables are still not verified** and are marked as such rather than filled in. The PDF would close the remainder.

## Abstract
Semantic operator systems like LOTUS and Palimpzest made it possible to declaratively express natural-language-predicate-based filtering/join/map/aggregate across tables, text, and images, but a "last-mile gap" remains: users must author the pipeline themselves. This paper proposes **NL2Pipe**, a middleware that **compiles** a natural-language question into an executable semantic operator pipeline. NL2Pipe goes through a 3-phase compilation: (1) grounding question entities to actual data and discovering implicit bridge entities that connect tables, text, and images, (2) generating a backend-agnostic action plan, and (3) generating execution code for the target backend. On complex cross-source workloads, it achieves **up to 60% higher F1** than baselines while maintaining bounded cost and competitive latency.

## Progression
- **peer** [ACE-SQL: Adaptive Co-Optimization via Empirical Credit Assignment for Text-to-SQL](260604_Paper_ACE_SQL_Adaptive_Co_Optimization_Empirical_Credit_Assignment_Text_To_SQL.md) · 260604
- **see also** [Semantic Layers for Reliable LLM-Powered Data Analytics: A Paired Benchmark of Accuracy and Hallucination Across Three Frontier Models](260428_Paper_Semantic_Layers_Reliable_LLM_Powered_Data_Analytics_Paired_Benchmark.md) · 260428
- **prev** [Semantic Operators: A Declarative Model for Rich, AI-based Data Processing](240716_Paper_Semantic_Operators_Declarative_Model_For_Rich_AI_Based_Data_Processing.md) · 240716 — NL2Pipe compiles natural language into semantic-operator pipelines with LOTUS/Palimpzest as its backend; this paper is that backend's formalism

# Memory-Orchestrated Semantic System (MOSS): An Auditable Agentic Memory Architecture

**Source** arXiv preprint · 2026-07-05 · [original](https://arxiv.org/abs/2607.04391) · Serge Lacasse (Faculté de musique, **Université Laval**, Québec, Canada); Jérémie Hatier, Alex Baker (Faculté des sciences et de génie, Université Laval). Correspondence: `serge.lacasse@mus.ulaval.ca`
**Difficulty** L2 · **Verdict** KEEP

## Abstract
Positions embedding-based RAG as structurally unfit for long-term agent memory — opaque by construction, hard to audit, bounded by the limits of vector representations — and proposes MOSS, an agentic memory architecture in which **the agent drives retrieval over a structured relational database**. The agent formulates the query; execution is **symbolic and reproducible** (once formulated, no LLM participates in the retrieval loop) and every step from indexing to answer formulation is logged, making the system *auditable by construction*. The conceptual vocabulary is derived inductively from the corpus rather than imposed as an external ontology. Evidence is a year-long single-scholar production deployment (a ~44M-token conversational corpus retroactively indexed to October 2024) rather than any controlled benchmark.

> **Rigor caveat**: no benchmark comparison exists — the authors state, verbatim, that MOSS "has not yet been evaluated on a benchmark corpus; **it has been lived in**." The paper's value is the longitudinal deployment testimony and the architectural posture (symbolic, auditable, relational), not measured deltas over vector-RAG/Mem0/Zep.
>
> ⚠️ **But that sentence carries a footnote this doc had dropped, and it changes the standing of the gap.** Footnote 9: "While **no single benchmark fits a system of this kind as a whole**, its components map onto appropriate existing benchmark types, **which we plan to use as evaluation proceeds**: document-QA settings used for reasoning-based, vectorless retrieval (e.g. FinanceBench-style or multi-hop document QA)…" So the authors are not claiming benchmarks are inapplicable — they claim no *whole-system* benchmark exists, and commit to component-level evaluation. Cite the absence as "not yet done, plan stated", not as a refusal.

**The paper's thesis sentence**, which the doc's framing had reduced to auditability alone: "we argue that **auditable, sovereign, structurally unbounded** memory is a precondition for AI agents intended to accompany a person or an organization **over years rather than sessions**." *Sovereignty* (self-hosted, user-owned, no vendor lock on the substrate) is a co-equal pillar and appears in the keyword list alongside "exocortex".

## Progression
- **peer** [From Unstructured Recall to Schema-Grounded Memory: Reliable AI Memory via Iterative, Schema-Aware Extraction](260430_Schema_Grounded_Memory_Reliable_AI_Memory_via_Iterative_Schema_Aware_Extraction.md) · 260430 · [Memanto: Typed Semantic Memory with Information-Theoretic Retrieval for Long-Horizon Agents](260423_Memanto_Typed_Semantic_Memory_Information_Theoretic_Retrieval_Long_Horizon_Agents.md) · 260423

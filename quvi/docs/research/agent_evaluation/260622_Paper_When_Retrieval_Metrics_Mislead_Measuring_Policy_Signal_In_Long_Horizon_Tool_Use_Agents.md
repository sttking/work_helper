# When Retrieval Metrics Mislead: Measuring Policy Signal in Long-Horizon Tool-Use Agents

**Source** arXiv preprint · 2026-06-22 · [original](https://arxiv.org/abs/2606.23937) · Tianyu Ding, Juan Pablo De la Cruz Weinstein (affiliations not listed on the arXiv page)
**Difficulty** L2 · **Verdict** CORE

## Abstract
In long-horizon tool-use agents, exact-match retrieval recall is commonly used as a proxy for whether the retriever *supplies useful policy context to the downstream decision model*. This paper tests that proxy for pre-action policy classification on **tau-bench** with **Qwen2.5-3B/7B** classifiers. Under gold-policy conditioning a compact **structured state** improves macro-F1 over raw trajectories by **0.13–0.17 after tuning**. Replacing the benchmark-designated policy clause with the **top-ranked retrieved clause**, the primary 3B classifier scores **0.58 vs 0.60** with gold (**Δ = −0.02**) — even though the governing clause is retrieved **at rank 1 for only 7% of airline states**. Controls place the signal floor at **0.32 (mismatched policy)** and **0.21 (no policy)**. Conclusion: **exact-match clause recall can underestimate downstream policy utility in this benchmark setting**, motivating evaluation with retrieved policies in the classification loop rather than recall alone.

> ⚠️ **The authors explicitly decline the stronger claim.** Their words: *"We do not detect a macro-F1 difference between retrieved and gold clauses in this configuration, **although the interval remains too wide to establish non-inferiority**."* The 95% task-cluster CI on that Δ = −0.02 is **[−0.23, +0.21]** — nearly half a macro-F1 point wide. This is a **null result with low power**, not a demonstration of equivalence. What *is* well-supported is the weaker and still useful claim: retrieved policy sits far above the mismatched (0.32) and absent (0.21) controls, so it carries **real signal** despite 7% exact-match.

## Progression
- **prev** [Solid-SQL: Enhanced Schema-linking based In-context Learning for Robust Text-to-SQL](../nl2sql/241217_Solid_SQL_Enhanced_Schema_Linking_ICL_Robust_Text_to_SQL.md) · 241217
- **peer** [ROSE: An Intent-Centered Evaluation Metric for NL2SQL](../nl2sql/260414_ROSE_Intent_Centered_Evaluation_Metric_NL2SQL.md) · 260414 · [Memory Harnesses for Long-Running Research Agents — Stefania Druga, Sakana.ai](../context_memory/260812_Blog_Memory_Harnesses_For_Long_Running_Research_Agents_Stefania_Druga_Sakana.md) · 260812
- **see also** [LinkAlign: Scalable Schema Linking for Real-World Large-Scale Multi-Database Text-to-SQL](../nl2sql/250324_LinkAlign_Scalable_Schema_Linking_Real_World_Large_Scale_Multi_Database.md) · 250324

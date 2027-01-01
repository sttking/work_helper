# The Laws of Context Allocation: Causal Measurement and Closed-Loop Orchestration in Generative Search

**Source** arXiv preprint · 2026-08-24 · [original](https://arxiv.org/abs/2608.23252) · Peiyang Liu, Xi Wang, Di Liang, Wei Ye (affiliations not listed on the arXiv abstract page)
**Difficulty** L3 · **Verdict** CORE
- **Source access**: arXiv abstract page only (no PDF read). The abstract carries the two-stage argument, the headline recall gain and the scaling claim; the factorial grid's design, the submodular scheduler's objective and any per-dataset table are not visible. Code, data and the causal instruments are released at https://github.com/PeiYangLiu/ascp.

## Abstract

As RAG shifts toward **diverse portfolio generation**, two bottlenecks stymie it: flawed measurement of evidence utilization, and suboptimal context-budget allocation. The paper resolves them *sequentially*. On measurement, it exposes a pervasive **"diagnostic illusion"** — standard relevance proxies fail catastrophically on hard negatives — and replaces them with an efficient **causal leave-one-out probe** that isolates generative reliance and formally calibrates the structural dilution of LLM attention. On allocation, it deploys that probe in a **deconfounded factorial grid** and argues that the prevailing strategy of **monolithic context widening is an architectural trap** penalized by relevance decay; allocating compute **iteratively across multiple sequential generations** instead drives portfolio-recall gains of **16.7–20.5 absolute percentage points**, scaling robustly up to 32B models. The two halves are unified into a deployable **closed-loop submodular scheduler**, augmented by an **attribution-steered contrastive decoder** that overrides LLM attention inertia to force fresh evidence integration.

## Progression
- **prev** [Bridge Evidence: Static Retrieval Utility Does Not Predict Causal Utility in Multi-Step Agentic Search](260716_Paper_Bridge_Evidence_Static_Retrieval_Utility_Does_Not_Predict_Causal_Utility_Multi_Step_Agentic_Search.md) · 260716 — diagnoses the static-vs-causal utility divergence; this closes the loop by making the causal measurement the allocation controller
- **prev** [Decision-Aware Memory Cards: Counterfactual-Inspired Context Selection and Compression for Tool-Using LLM Agents](260606_Paper_Decision_Aware_Memory_Cards_Counterfactual_Inspired_Context_Selection_Compression.md) · 260606 — one-shot counterfactual selection vs. the same probe inside a feedback loop
- **prev** [Scaling Test-Time Compute in Search Mode](260811_Blog_Scaling_Test_Time_Compute_In_Search_Mode.md) · 260811 — Laws of Context Allocation replaces caller-facing effort tiers with a causal-utility allocation controller
- **peer** [Less can be More: Relieving RAG Bottlenecks via Evidence Frontloading and Pressure-Adaptive Budgeting](260825_Paper_Less_Can_Be_More_Relieving_RAG_Bottlenecks_Via_Evidence_Frontloading_And_Pressure_Adaptive_Budgeting.md) · 260825

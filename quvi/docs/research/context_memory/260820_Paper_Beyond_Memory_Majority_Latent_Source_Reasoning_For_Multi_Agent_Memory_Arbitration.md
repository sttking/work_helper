# Beyond Memory Majority: Latent-Source Reasoning for Multi-Agent Memory Arbitration

**Source** arXiv preprint · 2026-08-20 · [original](https://arxiv.org/abs/2608.19701) · Chenchen Lin, Wenhao Yuan, Xuehe Wang, Edith Cheuk Han Ngai (corresponding)
**Difficulty** L3 · **Verdict** CORE

## Abstract

Long-term multi-agent systems accumulate memories written by different agents, and every existing aggregation method treats retrieved memories as **independent evidence** to be voted or weighted. That assumption fails when memories "inherit the same upstream source or shared bias, causing correlated evidence to be repeatedly counted and creating a **false majority**" — a failure the authors name **Memory Correlation Bias**. **CAMA** (Correlation-Aware Memory Arbitration) models retrieved memories as query-conditioned evidence groups, combines **neural dependency inference with provenance-based symbolic priors** to estimate the *effective number of independent evidence sources*, and arbitrates at the level of latent evidence factors rather than entries. Because critical independent evidence may be missing from the initial retrieval, CAMA additionally learns a **sequential recovery policy** that expands retrieval or traces upstream sources under a budget before deciding.

## Progression
- **prev** [Mi-Memory: A Lifecycle Memory Framework for Personal AI](260721_Paper_Mi_Memory_A_Lifecycle_Memory_Framework_For_Personal_AI.md) · 260721
- **rival** [Reconcile Once, Write Anytime: A Trust-Tiered Librarian and a Multi-Agent Writer for Drift-Free, Point-in-Time Research](260813_Paper_Reconcile_Once_Write_Anytime_A_Trust_Tiered_Librarian_And_A_Multi_Agent_Writer.md) · 260813 — curator-declared trust tier as arbitration key vs. estimated evidence independence
- **peer** [Whose Facts Win? LLM Source Preferences under Knowledge Conflicts](260107_Paper_Whose_Facts_Win_LLM_Source_Preferences_Under_Knowledge_Conflicts.md) · 260107

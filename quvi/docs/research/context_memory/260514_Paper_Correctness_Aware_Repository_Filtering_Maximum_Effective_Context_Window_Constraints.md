# Correctness-Aware Repository Filtering Under Maximum Effective Context Window Constraints

**Source** arXiv preprint · 2026-05-14 · [original](https://arxiv.org/abs/2605.14362) · Shweta Mishra (Independent Researcher)
**Difficulty** L3 · **Verdict** CORE

## Abstract

Modern repositories contain large non-code artifacts (generated files, lockfiles, datasets, assets) that rapidly exhaust the context window. This paper proposes a **pre-execution, size-based heuristic filter** — it intercepts the repository scan before tokenization and filters files using **only OS-level stat() metadata**. SizeFilter achieves a mean 79.6% (±13.2%) token reduction at 0.30 ms overhead, and HybridFilter achieves an 89.3% (±9.0%) reduction across 10 open-source repositories. Evaluated with CodeLlama-7B-Instruct, file-level accuracy under filtering is 72% vs. baseline 25%. With under 0.01 ms decision overhead per file and no indexing required, it avoids the heavy setup of semantic retrieval.

## Progression
- **peer** [Not All RAGs Are Created Equal: A Component-Wise Empirical Study for Software Engineering Tasks](260514_Paper_Not_All_RAGs_Are_Created_Equal_Component_Wise_Empirical_Study_Software_Engineering.md) · 260514

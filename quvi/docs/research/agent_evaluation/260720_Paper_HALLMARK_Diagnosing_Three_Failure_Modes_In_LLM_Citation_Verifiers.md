# HALLMARK: Diagnosing Three Failure Modes in LLM Citation Verifiers

**Source** arXiv preprint · 2026-07-20 · [original](https://arxiv.org/abs/2607.18360) · Patrik Reizinger, Wieland Brendel
**Difficulty** L3 · **Verdict** CORE

## Abstract
LLMs now draft literature reviews, so fabricated references are a live risk (GPTZero found 53 papers with hallucinated citations in NeurIPS 2025's accepted set). Rule- and LLM-based citation verifiers are emerging, but **no shared benchmark compares them or gives failure diagnostics**. HALLMARK makes the **verifier itself the benchmarked object**: **2,526 BibTeX entries across 14 hallucination types, three difficulty tiers, six diagnostic sub-tests per entry, and a contamination-resistant held-out split**. Evaluating a DOI-lookup baseline, frontier LLMs zero-shot, tool-augmented agents, and a co-designed rule-based verifier, one result is consistent: **the false-positive rate, not recall, decides deployability**. Three failure modes: agentic lookups buy recall but inflate false positives; at a venue-realistic base rate, the order-of-magnitude spread in FPRs governs whether flags are true catches or noise; and most LLMs **over-flag papers published past their training cutoff**. FPR is the deployment bottleneck, but an *undetected* fabrication remains the costlier error for the scientific record.

🔑 **Scope limit, stated by the paper and load-bearing for any transfer**: HALLMARK "targets citation **metadata** — detecting fabricated, inconsistent, or nonexistent bibliographic records — **not claim-level hallucination, which needs full-text analysis and is an orthogonal problem**." Every result below is about verifying *records*, not *assertions*.

⚠️ **The "FPR decides" headline is explicitly regime-conditional, not universal** (§7, Table 6). The paper calibrates it to "the reviewer-bound venue-audit regime: low prevalence, finite reviewer attention, a false alarm cheap to dismiss," and states the operating point is set by three quantities — **prevalence, the cost ratio c_FN/c_FP, and reviewer capacity**. Where a miss is far costlier, or a downstream human stage absorbs false alarms, "recall plus human triage dominates." The authors are explicit that the two takeaways "are not in tension; they name different aspects of the (prevalence, c_FN/c_FP, capacity) space."

## Progression
- **prev** [GraphEval: A Knowledge-Graph Based LLM Hallucination Evaluation Framework](240715_Paper_GraphEval_Knowledge_Graph_Based_LLM_Hallucination_Evaluation_Framework.md) · 240715
- **prev** [Catching One in Five: LLM-as-Judge Blind Spots in Production Multi-Turn Transaction Agents](260609_Paper_Catching_One_In_Five_LLM_As_Judge_Blind_Spots_Production_Multi_Turn_Transaction_Agents.md) · 260609
- **prev** [ToolFailBench: Diagnosing Tool-Use Failures in LLM Agents](260706_Paper_ToolFailBench_Diagnosing_Tool_Use_Failures_In_LLM_Agents.md) · 260706

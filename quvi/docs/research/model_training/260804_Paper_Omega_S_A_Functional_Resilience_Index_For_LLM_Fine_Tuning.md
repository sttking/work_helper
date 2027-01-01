# Omega-S: A Functional Resilience Index for LLM Fine-Tuning

**Source** arXiv preprint · 2026-08-04 · [original](https://arxiv.org/abs/2608.03887) · Alberto Acedo (affiliation not listed on the arXiv abstract page)
**Difficulty** L3 · **Verdict** KEEP
- **Source access**: arXiv abstract page only; the penalty's closed form and the full baseline sweep are unverified.

## Abstract

Fine-tuning degrades prior knowledge, and the standard remedies all need something extra — previous-task data (replay), a Fisher estimation pass (EWC), or a stored copy of the old weights (function-space methods). **Omega-S** is "a drop-in penalty computed from the **weight matrix alone**: it needs no previous-task data, no Fisher matrix and no stored copy of the old weights," and adds **under 4%** to training step cost. On **Llama-3-8B with LoRA**, code-to-prose adaptation, retention rises from **0.173 → 0.238 absolute pass@1 on HumanEval** — a retention ratio of **62.9% → 84.1%**. It beats no-regularization on **9/10 seeds (p = 0.011)**, tuned weight decay on **10/10 (p = 0.002)**, and tuned EWC on **8/10 (p = 0.014)**. A mechanistic postscript: testing showed the composite **reduces to a penalty on the variance of node degrees**, contrary to the topological construction it was derived from. Reproducibility caveat stated by the author: identical configurations show a retention-ratio standard deviation of **0.104** across runs.

## Progression
- **prev** [The Intruder Threshold: A Spectral Law for LoRA Fine-Tuning](260726_Paper_Intruder_Threshold_Spectral_Law_For_LoRA_Fine_Tuning.md) · 260726 — same W-only spectral quantity, moved from pre-hoc budget rule to differentiable loss penalty

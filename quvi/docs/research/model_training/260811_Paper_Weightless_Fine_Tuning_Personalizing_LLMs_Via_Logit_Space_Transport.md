# Weightless Fine-Tuning: Personalizing LLMs via Logit-Space Transport

**Source** arXiv preprint · 2026-08-11 · [original](https://arxiv.org/abs/2608.11342) · Bohan Zhang, Anqi Ni, Yixin Wang, Paramveer S. Dhillon (affiliations not listed on the arXiv abstract page)
**Difficulty** L3 · **Verdict** CORE
- **Source access**: arXiv abstract page only (no PDF read). The construction of the cross-prefix transport operator, the role of dropout patterns in deriving it, the identity of the three benchmarks, the baselines compared against, and any ablation are **unverified**.

## Abstract

**Weightless Fine-Tuning (WFT)** personalizes an LLM to an author **without modifying any weights**. It computes **supervised residuals on an author's training sequence** and **transports them to the current prompt through a cross-prefix transport operator** derived from dropout patterns. Across **three benchmarks**, WFT "**approaches SFT performance using less than 7% of the effective computation**." The mechanism claim is supported by a representational check: the **cosine similarity between the logit shifts induced by WFT and by SFT is 0.875 over 95% of the next-token probability mass** — i.e. WFT reproduces the *direction* of the adaptation SFT would have applied, without taking a gradient step on the parameters.

> **Note against the curate record**: the day's curate pass, working from a truncated listing, recorded "no benchmark/ablation contribution" and treated the SFT-parity claim as merely asserted. The full abstract does carry a three-benchmark evaluation, a compute ratio (<7%), and a direct SFT-alignment measurement (0.875 cosine over 95% of the mass). The verdict is unchanged — this remains a mechanism paper — but the evidence base is stronger than recorded.

## Progression
- **prev** [Stuffing Context is not Memory, Updating Weights is](251229_stuffing_context_not_memory_updating_weights.md) · 251229 — context-vs-weights dichotomy that this paper shows is not exhaustive
- **prev** [Fine-tuning vs. In-context Learning in Large Language Models: A Formal Language Learning Perspective](260425_Fine_tuning_vs_In_context_Learning_Formal_Language_Perspective.md) · 260425 — formal characterization of the two modes; logit-space transport is a third the formalism does not cover
- **prev** [Supervised Fine-Tuning vs. In-Context Learning: An Equilibrium Analysis of LLM Personalization under Congestion](260715_Paper_Supervised_Fine_Tuning_Vs_In_Context_Learning_An_Equilibrium_Analysis.md) · 260715
- **peer** [PRISM-X: Experiments on Personalised Fine-Tuning with Human and Simulated Users](260513_Paper_PRISM_X_Personalised_Fine_Tuning_Human_Simulated_Users.md) · 260513

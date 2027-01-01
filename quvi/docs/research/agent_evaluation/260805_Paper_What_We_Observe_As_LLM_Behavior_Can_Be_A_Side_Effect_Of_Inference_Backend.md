# What We Observe as LLM Behavior Can Be a Side-effect of Inference Backend

**Source** arXiv preprint · 2026-08-05 · [original](https://arxiv.org/abs/2608.04714) · Shahed Masoudian, Passant Shafaei, Monorama Swain, Markus Schedl (affiliations not listed on the arXiv abstract page)
**Difficulty** L3 · **Verdict** CORE
- **Source access**: arXiv abstract page only; the variance-decomposition method, the per-benchmark tables, and the framework version list are unverified.

## Abstract

"Benchmark scores are reported as properties of a model, yet the inference framework used to produce them, such as HuggingFace, vLLM, or Ollama, are considered non-influential and their names and versions are almost never disclosed." The paper runs a **fully-crossed study** — 3 instruction-tuned models × 5 inference frameworks × 6 benchmarks × 4 generation modes — to measure how much of a reported score belongs to the serving stack. The finding: the backend is a **non-negligible factor**, and "even under greedy, sampling-noise-free decoding, changing the backend can significantly alter model performance"; the effect is **structural and strongly model-dependent**. Decomposing variance by generation mode attributes "roughly **39%**" of the out-of-the-box variability a practitioner sees to the backend, with the remainder coming from sampling noise and each framework's *default generation parameters* — "both of which are avoidable by disclosing and matching the generation configuration." Divergences are more pronounced on **factual** than on social-bias benchmarks. The recommendation is to disclose backend, version, and full generation configuration, and to use deterministic decoding for cross-backend comparison.

## Progression
- **peer** [Output Format x Model Identity: Interaction Effects in Single-Round Coding Agent Performance](260723_Paper_Output_Format_X_Model_Identity_Interaction_Effects_In_Single_Round_Coding_Agent_Performance.md) · 260723 · [How enabling two settings tripled our scores on the ARC-AGI-3 benchmark](260729_Blog_How_Enabling_Two_Settings_Tripled_Our_Scores_On_The_ARC_AGI_3_Benchmark.md) · 260729

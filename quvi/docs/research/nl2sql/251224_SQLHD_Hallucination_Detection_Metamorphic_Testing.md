# Hallucination Detection for LLM-based Text-to-SQL Generation via Two-Stage Metamorphic Testing

**Source** arXiv · 2025-12-24 · [original](https://arxiv.org/abs/2512.22250) · Bo Yang, **Yifen** Xia (**Beijing Forestry University**) · Weisong Sun, Yang Liu (**Nanyang Technological University**)
**Difficulty** L2 · **Verdict** CORE

## Abstract
Proposes SQLHD, which detects hallucination (the generation of unrealistic/illogical SQL) in LLM-based Text-to-SQL **without ground truth**. **Building on the foundation laid by [NL2SQL-BUGs (250315)](250315_NL2SQL_BUGs_Semantic_Error_Benchmark.md), which established an expert-annotation-based 9-category/31-subcategory bug taxonomy, it extends the evaluation pipeline one step further with ground-truth-free automatic detection, achieving F1 82.76% with a 2-stage metamorphic test of 8 structure-aware MRs + 9 logic-aware MRs.** Through two-stage metamorphic testing, stage 1 detects schema-linking hallucination with 8 structure-aware Metamorphic Relations (MRs), and stage 2 detects logical-synthesis hallucination with 9 logic-aware MRs. It reports F1 of **69.36%–82.76%** — the min and max across a grid of 5 models × 4 datasets, with **recall 90–98% but precision only 54.55–72.41%** — and claims to outperform LLM Self-Evaluation (asserted without a numerical baseline table).

## Progression
- **prev** [NL2SQL-BUGs: A Benchmark for Detecting Semantic Errors](250315_NL2SQL_BUGs_Semantic_Error_Benchmark.md) · 250315
- **next** [Can AI Agents Answer Your Data Questions? A Benchmark for Data Agents](260321_Data_Agent_Benchmark_DAB.md) · 260321 — extends the NL-15 eval family
- **next** [LatentRefusal: Latent-Signal Refusal for Unanswerable Text-to-SQL Queries](260115_LatentRefusal_Latent_Signal_Refusal_For_Unanswerable_Queries.md) · 260115
- **next** [ErrorLLM: Modeling SQL Errors for Text-to-SQL Refinement](260304_ErrorLLM_Modeling_SQL_Errors_For_Text_to_SQL_Refinement.md) · 260304
- **next** [SpotIt+: Verification-based Text-to-SQL Evaluation with Database Constraints](260304_SpotIt_Plus_Verification_Based_Text_to_SQL_Evaluation.md) · 260304

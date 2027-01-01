# An Efficient and Effective Evaluator for Text2SQL Models on Unseen and Unlabeled Data

**Source** ICDE 2026 · 2026-03-08 · [original](https://arxiv.org/abs/2603.07841) · Trinh Pham, Thanh Tam Nguyen, Viet Huynh, Hongzhi Yin, Quoc Viet Hung Nguyen — v1 2026-03-08, **last revised v2 2026-07-26** (verified against v2); **code released**
**Difficulty** L3 · **Verdict** CORE
> 🔴 **The method described in this document is not the paper's method.** It records "output pattern analysis" — SQL structure distribution, confidence patterns, consistency metrics — i.e. reference-free introspection of the model's own generations. **FusionSQL is a trained regressor.** It is a **3-layer MLP `g_θ(Δ)`** that maps **train–test distribution-shift descriptors** to predicted dataset-level execution accuracy, learned on a purpose-built **9.4M-query synthetic corpus (FusionDataset)** with meta-learning for transfer to unseen models. Confidence/self-consistency signals are what the paper positions itself **against** (ATC, DoC), not what it uses.

## Abstract

We propose FusionSQL, a system for **evaluating Text2SQL models on new datasets without labels**. **Where [SpotIt+ (260304)](260304_SpotIt_Plus_Verification_Based_Text_to_SQL_Evaluation.md) sharpened correctness verification but still assumed a gold SQL to compare against, FusionSQL removes the gold-label dependency entirely, estimating quality from the model's own output-distribution patterns.** Existing evaluation relies on benchmarks with gold SQL, but in real deployment environments there are no reference labels. FusionSQL **analyzes the system's own output patterns** to characterize how the target dataset differs from the training data, and estimates quality on that basis. It supports practical scenarios such as pre-release validation, continuous monitoring, and quality-decline detection.

## Progression
- **prev** [SpotIt+: Verification-based Text-to-SQL Evaluation with Database Constraints](260304_SpotIt_Plus_Verification_Based_Text_to_SQL_Evaluation.md) · 260304
- **prev** [The Dawn of Natural Language to SQL: Are We Fully Ready? (NL2SQL360)](240603_NL2SQL360_Dawn_Natural_Language_to_SQL.md) · 240603
- **prev** [NL2SQL-BUGs: A Benchmark for Detecting Semantic Errors](250315_NL2SQL_BUGs_Semantic_Error_Benchmark.md) · 250315
- **prev** [Pervasive Annotation Errors Break Text-to-SQL Benchmarks and Leaderboards](260118_Paper_Pervasive_Annotation_Errors_Break_Text_To_SQL_Benchmarks_And_Leaderboards.md) · 260118
- **peer** [TraceSQL: Traceable Answerability Estimation for Reference-Free Text-to-SQL Verification](260818_Paper_TraceSQL_Traceable_Answerability_Estimation_For_Reference_Free_Text_To_SQL_Verification.md) · 260818

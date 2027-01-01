# Agent-Agnostic Evaluation of SQL Accuracy in Production Text-to-SQL Systems

**Source** arXiv preprint · 2026-04-30 · [original](https://arxiv.org/abs/2604.28049) · Taslim Jamal Arif, Kuldeep Singh — ⚠️ **no institutional affiliation is given**; both list personal gmail addresses
**Difficulty** L3 · **Verdict** CORE
🔴 **The framework's own validity is never tested.** §7 "Evaluation Results" is **a single table reporting STEF's scores for three anonymised agents** — no dataset, no query count, no human-agreement study, no correlation against execution accuracy, no baseline comparison. `agreement`, `precision`, `recall`, `f1` and `ablation` all return **0 occurrences**. Nothing in the paper establishes that a STEF score of 87.4 corresponds to SQL being correct. Given this document's high inbound link count, that limit should travel with every citation of it.

## Abstract

Text-to-SQL evaluation in production has an intrinsic difficulty that existing benchmarks do not address — whether rule-based SQL matching or a schema-dependent semantic parser, both presuppose access to a ground-truth query and a structured schema, yet in real deployment neither is typically available. **As the next step in the NL-2 evaluation progression — where [«Text-to-SQL Benchmarks are Broken» (260118)](260118_Paper_Pervasive_Annotation_Errors_Break_Text_To_SQL_Benchmarks_And_Leaderboards.md) raised the reliability of static benchmarks via BIRD 52.8%/Spider 62.8% annotation errors, [«Both Ends Count» (260225)](260225_Both_Ends_Count_Text_to_Big_SQL.md) raised cost metrics, and «SpotIt+» (260304) raised SMT formal verification in turn — this work steps further toward production-runtime evaluation that removes both schema and gold.** As a result, production text-to-SQL agents are effectively unevaluable after developer-time testing, leaving no feedback loop for silent quality degradation. STEF (Schema-agnostic Text-to-SQL Evaluation Framework) is a production-native evaluation system that operates solely on natural-language inputs: the user question, an enriched reformulation, and the generated SQL. It extracts semantic specifications from both the NL and SQL representations, performs normalized feature alignment, and produces an interpretable 0-100 accuracy score via a composite metric of filter alignment · semantic verdict · evaluator confidence.

⚠️ Two framing corrections before this is cited: STEF is an **LLM-as-judge** system (a single prompted evaluator call, §6.1 — the paper places itself in that related-work family), and its **empirical section is one table of three anonymised agents' own STEF scores**, with no validation that the score corresponds to correctness.

## Progression
- **prev** [Both Ends Count! Just How Good are LLM Agents at "Text-to-Big SQL"?](260225_Both_Ends_Count_Text_to_Big_SQL.md) · 260225
- **prev** [SpotIt+: Verification-based Text-to-SQL Evaluation with Database Constraints](260304_SpotIt_Plus_Verification_Based_Text_to_SQL_Evaluation.md) · 260304
- **prev** [ELT-Bench-Verified: Benchmark Quality Issues Underestimate AI Agent Capabilities](260331_ELT_Bench_Verified_Benchmark_Quality_Issues_Underestimate_AI_Agent_Capabilities.md) · 260331
- **prev** [SQLStructEval: Structural Evaluation of LLM Text-to-SQL Generation](260408_SQLStructEval_Structural_Evaluation_LLM_Text_to_SQL.md) · 260408
- **prev** [ROSE: An Intent-Centered Evaluation Metric for NL2SQL](260414_ROSE_Intent_Centered_Evaluation_Metric_NL2SQL.md) · 260414
- **prev** [SQLyzr: A Comprehensive Benchmark and Evaluation Platform for Text-to-SQL](260423_SQLyzr_Comprehensive_Benchmark_Evaluation_Platform_Text_to_SQL.md) · 260423
- **prev** [SynSQL: Synthesizing Relational Databases for Robust Evaluation of Text-to-SQL Systems](260429_SynSQL_Synthesizing_Relational_Databases_Robust_Evaluation_Text_to_SQL.md) · 260429
- **prev** [Pervasive Annotation Errors Break Text-to-SQL Benchmarks and Leaderboards](260118_Paper_Pervasive_Annotation_Errors_Break_Text_To_SQL_Benchmarks_And_Leaderboards.md) · 260118 — production eval inheriting the trust-the-gold-not-the-leaderboard concern
- **next** [Anatomy of a Query: W5H Dimensions and FAR Patterns for Text-to-SQL Evaluation](260507_Paper_Anatomy_Of_A_Query_W5H_FAR_Patterns_Text_To_SQL_Evaluation.md) · 260507
- **next** [PolySQL: Scaling Text-to-SQL Evaluation Across SQL Dialects via Automated Backend Isomorphism](260508_Paper_PolySQL_Scaling_Text_to_SQL_Evaluation_Across_SQL_Dialects.md) · 260508
- **peer** [TraceSQL: Traceable Answerability Estimation for Reference-Free Text-to-SQL Verification](260818_Paper_TraceSQL_Traceable_Answerability_Estimation_For_Reference_Free_Text_To_SQL_Verification.md) · 260818

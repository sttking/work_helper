# Both Ends Count! Just How Good are LLM Agents at "Text-to-Big SQL"?

**Source** arXiv · 2026-02-25 · [original](https://arxiv.org/abs/2602.21480) · Germán T. Eizaguirre (**Universitat Rovira i Virgili**), Lars Tissen (**RWTH Aachen**), Marc Sánchez-Artigas (**Universitat Rovira i Virgili**) — _corrected: Eizaguirre is URV, not RWTH_
**Difficulty** L3 · **Verdict** CORE

## Abstract

Text-to-SQL and Big Data are each actively benchmarked, but **evaluation research combining the two fields is absent**. **[Benchmarks Broken (260118)](260118_Paper_Pervasive_Annotation_Errors_Break_Text_To_SQL_Benchmarks_And_Leaderboards.md) demonstrated that annotation errors in existing benchmarks distort leaderboard rankings, but it did not address the problem that the evaluation metrics themselves fail to reflect the cost/latency of a Big Data setting.** In practice, Text-to-SQL systems are embedded in large-scale data-processing workflows, where a trivial translation error on small data incurs enormous cost/latency at scale — a problem existing metrics ignore entirely. This paper introduces new metrics (VES\*, VCES, CVQ) for evaluating **"Text-to-Big SQL"** and conducts an extensive evaluation of 11 frontier models.

## Progression
- **prev** [Pervasive Annotation Errors Break Text-to-SQL Benchmarks and Leaderboards](260118_Paper_Pervasive_Annotation_Errors_Break_Text_To_SQL_Benchmarks_And_Leaderboards.md) · 260118
- **prev** [RubikSQL: Lifelong Learning Agentic KB as an Industrial NL2SQL System](250825_RubikSQL_Lifelong_Learning_Agentic_KB_For_Industrial_NL2SQL.md) · 250825
- **next** [SpotIt+: Verification-based Text-to-SQL Evaluation with Database Constraints](260304_SpotIt_Plus_Verification_Based_Text_to_SQL_Evaluation.md) · 260304
- **next** [Agent-Agnostic Evaluation of SQL Accuracy in Production Text-to-SQL Systems](260430_STEF_Agent_Agnostic_Evaluation_SQL_Accuracy_Production_Text_to_SQL.md) · 260430
- **next** [SynSQL: Synthesizing Relational Databases for Robust Evaluation of Text-to-SQL Systems](260429_SynSQL_Synthesizing_Relational_Databases_Robust_Evaluation_Text_to_SQL.md) · 260429
- **next** [Cost-Aware Optimization for Agentic Query Execution](260602_Cost_Aware_Optimization_Agentic_Query_Execution.md) · 260602

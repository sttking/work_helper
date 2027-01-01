# TopBench: A Benchmark for Implicit Prediction and Reasoning over Tabular Question Answering

**Source** arXiv preprint · 2026-04-30 · [original](https://arxiv.org/abs/2604.28076) · An-Yang Ji, Jun-Peng Jiang, De-Chuan Zhan, Han-Jia Ye (Nanjing University, LAMDA)
**Difficulty** L3 · **Verdict** CORE
- **Benchmark**: https://github.com/LAMDA-Tabular/TopBench
> **Provenance.** Written from the abstract ("quantitative numbers are not disclosed at the abstract level"). The full text at `arxiv.org/html/2604.28076v1` is **complete** — 19 tables including the main results grid, three ablations, a predict-only upper bound, and an appendix of construct-validity checks (human authenticity audit, cross-family judge robustness, truncation-policy comparison, metric-sensitivity sweep). Nothing in the doc was *wrong*; the numbers and the two qualifying findings below were simply absent.

## Abstract

Existing tabular QA evaluation is skewed toward lookup and aggregation, and fails to address the implicitly predictive questions real users actually ask — questions that "are not written directly in the data but must be answered by reasoning from the data." TopBench provides 779 samples across 4 sub-tasks — single-point prediction, decision making, treatment effect analysis, and complex filtering — and evaluates responses in a text + structured table format. Experiments show that current LLMs often get stuck at the intent recognition stage, so even when given a predictive question they fall back to lookup. The paper concludes that accurate implicit reasoning requires clarifying the user intent first, and that more sophisticated modeling and reasoning capabilities are needed.

## Progression
- **prev** [CLARITY: A Framework and Benchmark for Conversational Language Ambiguity and Unanswerability in Interactive NL2SQL Systems](260424_CLARITY_Conversational_Language_Ambiguity_Unanswerability_Interactive_NL2SQL.md) · 260424
- **see also** [Pervasive Annotation Errors Break Text-to-SQL Benchmarks and Leaderboards](260118_Paper_Pervasive_Annotation_Errors_Break_Text_To_SQL_Benchmarks_And_Leaderboards.md) · 260118

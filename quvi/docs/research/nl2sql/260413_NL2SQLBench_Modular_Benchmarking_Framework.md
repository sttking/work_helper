# NL2SQLBench: A Modular Benchmarking Framework for LLM-Enabled NL2SQL Solutions

**Source** arXiv preprint · 2026-04-13 · [original](https://arxiv.org/abs/2604.16493) · Shizheng Hou, Wenqi Pei, Nuo Chen, Quang-Trung Ta, Peng Lu, Beng Chin Ooi
**Difficulty** L4 · **Verdict** CORE
> ⚠️ **The metric suite — the paper's actual contribution — was paraphrased rather than recorded.** The document lists plausible-sounding metric names ("revision success rate, accuracy delta", "generation latency, number of calls", "revision overhead"). The paper defines **named metrics with formulas**, and the ones it is proudest of are the **regression** metrics the doc omits entirely. Corrected below.

## Abstract

**In the line where NL2SQL360 (240603) introduced the pioneer of evaluation frameworks and [Benchmarks are Broken (260118)](260118_Paper_Pervasive_Annotation_Errors_Break_Text_To_SQL_Benchmarks_And_Leaderboards.md) called for reform, this work standardizes multi-axis evaluation.**

To address the problem that systematic evaluation lags behind the rapid advance of LLM-based NL2SQL technology, this paper proposes **NL2SQLBench**, the first **modular evaluation and benchmarking framework**. It decomposes an NL2SQL system into three core modules — **Schema Selection**, **Candidate Generation**, and **Query Revision** — and proposes **fine-grained metrics** for each, systematically quantifying module-level effectiveness and efficiency. Implemented as a flexible multi-agent framework, it supports configurable benchmarking of diverse NL2SQL approaches. Evaluating 10 representative open-source methods on BIRD and ScienceBenchmark with DeepSeek-V3 and GPT-4o mini, the paper finds not only room for accuracy improvement in existing methods but also **serious computational inefficiency that impedes real deployment**, and it points out the **inaccurate gold SQL annotations** and **limitations of the evaluation rules** in current benchmark datasets.

## Progression
- **prev** [SQaLe: A Large Text-to-SQL Corpus Grounded in Real Schemas](251216_SQaLe_Large_Text_to_SQL_Corpus.md) · 251216
- **prev** [ELT-Bench-Verified: Benchmark Quality Issues Underestimate AI Agent Capabilities](260331_ELT_Bench_Verified_Benchmark_Quality_Issues_Underestimate_AI_Agent_Capabilities.md) · 260331
- **prev** [Pervasive Annotation Errors Break Text-to-SQL Benchmarks and Leaderboards](260118_Paper_Pervasive_Annotation_Errors_Break_Text_To_SQL_Benchmarks_And_Leaderboards.md) · 260118
- **next** [SQLyzr: A Comprehensive Benchmark and Evaluation Platform for Text-to-SQL](260423_SQLyzr_Comprehensive_Benchmark_Evaluation_Platform_Text_to_SQL.md) · 260423

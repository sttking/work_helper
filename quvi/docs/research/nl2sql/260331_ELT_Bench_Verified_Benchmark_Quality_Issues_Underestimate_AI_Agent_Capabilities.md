# ELT-Bench-Verified: Benchmark Quality Issues Underestimate AI Agent Capabilities

**Source** arXiv preprint · 2026-03-31 · [original](https://arxiv.org/abs/2603.29399) · Christopher Zanoli, Andrea Giovannini, Tengjun Jin, Ana Klimovic, Yotam Perlitz
**Difficulty** L2 · **Verdict** CORE

## Abstract

Building Extract-Load-Transform (ELT) pipelines is a labor-intensive data-engineering task and a high-impact target for AI automation. On ELT-Bench, the first end-to-end ELT pipeline-building benchmark, AI agents initially showed low success rates and were judged to lack practicality. This paper re-examines that result and identifies two factors causing agent capability to be substantially underestimated. First, re-evaluating ELT-Bench with upgraded LLMs, the extraction and loading stages were mostly solved and transformation performance also improved greatly. Second, the authors developed an Auditor-Corrector methodology combining scalable LLM-based root-cause analysis with rigorous human validation (inter-annotator agreement Fleiss' kappa = 0.85) to audit benchmark quality. Applying it to ELT-Bench, most failed transformation tasks contained benchmark-attributable errors such as rigid evaluation scripts, ambiguous specifications, and incorrect ground truth. Building on this finding, they constructed ELT-Bench-Verified with improved evaluation logic and corrected ground truth, and on re-evaluation a meaningful performance improvement appeared from benchmark fixes alone. This result is consistent with the observation of annotation errors in text-to-SQL benchmarks and suggests that quality problems in data-engineering evaluation are systematic.

## Progression
- **prev** [ReViSQL: Achieving Human-Level Text-to-SQL](260320_ReViSQL_Achieving_Human_Level_Text_to_SQL.md) · 260320
- **next** [NL2SQLBench: A Modular Benchmarking Framework for LLM-Enabled NL2SQL Solutions](260413_NL2SQLBench_Modular_Benchmarking_Framework.md) · 260413
- **next** [Agent-Agnostic Evaluation of SQL Accuracy in Production Text-to-SQL Systems](260430_STEF_Agent_Agnostic_Evaluation_SQL_Accuracy_Production_Text_to_SQL.md) · 260430
- **next** [SynSQL: Synthesizing Relational Databases for Robust Evaluation of Text-to-SQL Systems](260429_SynSQL_Synthesizing_Relational_Databases_Robust_Evaluation_Text_to_SQL.md) · 260429
- **next** [SALUS: Automated Auditing of NL-to-SQL Benchmarks through Weak Supervision of Multi-Agent Output](261004_Paper_SALUS_Automated_Auditing_Of_NL_To_SQL_Benchmarks_Through_Weak_Supervision_Of_Multi_Agent_Output.md) · 261004 — ELT-Bench-Verified pairs an LLM Auditor with a human Corrector; SALUS replaces the human with weak supervision over multi-agent votes and learned per-agent trust
- **peer** [AvalancheBench: Evaluating Enterprise Data Agents Through Latent World Recovery](260522_Paper_AvalancheBench_Evaluating_Enterprise_Data_Agents_Latent_World_Recovery.md) · 260522 · [Automated Benchmark Auditing for AI Agents and Large Language Models](../agent_evaluation/260525_Automated_Benchmark_Auditing_For_AI_Agents_And_Large_Language_Models.md) · 260525

# SynSQL: Synthesizing Relational Databases for Robust Evaluation of Text-to-SQL Systems

**Source** arXiv preprint · 2026-04-29 · [original](https://arxiv.org/abs/2604.27261) · Mohammadamin Habibollah, Davood Rafiei — **Department of Computing Science, University of Alberta**
**Difficulty** L3 · **Verdict** CORE

## Abstract

Text-to-SQL evaluation is fragile in the way it judges correctness by executing predicted/gold queries on a single static database. **As the next axis in the NL-2 evaluation line of work — where [「Text-to-SQL Benchmarks are Broken」(260118)](260118_Paper_Pervasive_Annotation_Errors_Break_Text_To_SQL_Benchmarks_And_Leaderboards.md) attacked annotation errors and 「SpotIt+」(260304) attacked formal equivalence — SynSQL synthesizes and varies the evaluation DB instance itself to reveal the 3-14%p of errors that static single-DB evaluation hid.** SynSQL verifies whether an LLM can directly synthesize semantically appropriate, schema-consistent relational data from a natural-language question. It operates in three stages — schema selection, question-guided data synthesis, and constraint-aware critique with refinement. Across 10 models on the Spider, BIRD, and Spider 2.0 benchmarks, a 3-14%p performance drop relative to static evaluation is observed, revealing errors that were hidden by a single static database. It positions synthetic databases as a new lens for research on LLM reasoning, controllability, and robustness.

## Progression
- **prev** [Both Ends Count! Just How Good are LLM Agents at "Text-to-Big SQL"?](260225_Both_Ends_Count_Text_to_Big_SQL.md) · 260225
- **prev** [ELT-Bench-Verified: Benchmark Quality Issues Underestimate AI Agent Capabilities](260331_ELT_Bench_Verified_Benchmark_Quality_Issues_Underestimate_AI_Agent_Capabilities.md) · 260331
- **prev** [DPC: Training-Free Text-to-SQL Candidate Selection via Dual-Paradigm Consistency](260416_DPC_Training_Free_Text_to_SQL_Candidate_Selection.md) · 260416
- **prev** [SPENCE: A Syntactic Probe for Detecting Contamination in NL2SQL Benchmarks](260420_SPENCE_Syntactic_Probe_Contamination_NL2SQL_Benchmarks.md) · 260420
- **prev** [SQLyzr: A Comprehensive Benchmark and Evaluation Platform for Text-to-SQL](260423_SQLyzr_Comprehensive_Benchmark_Evaluation_Platform_Text_to_SQL.md) · 260423
- **prev** [Pervasive Annotation Errors Break Text-to-SQL Benchmarks and Leaderboards](260118_Paper_Pervasive_Annotation_Errors_Break_Text_To_SQL_Benchmarks_And_Leaderboards.md) · 260118 — same benchmark-reliability problem from the synthetic-data side
- **next** [Agent-Agnostic Evaluation of SQL Accuracy in Production Text-to-SQL Systems](260430_STEF_Agent_Agnostic_Evaluation_SQL_Accuracy_Production_Text_to_SQL.md) · 260430
- **peer** [Same Data, Different Schemas: Robustness of LLM-based Text-to-SQL](260525_Paper_Same_Data_Different_Schemas_Robustness_LLM_Text_to_SQL.md) · 260525 · [AvalancheBench: Evaluating Enterprise Data Agents Through Latent World Recovery](260522_Paper_AvalancheBench_Evaluating_Enterprise_Data_Agents_Latent_World_Recovery.md) · 260522
- **peer** [ParSEval: Plan-aware Test Database Generation for SQL Equivalence Evaluation](250701_Paper_ParSEval_Plan_Aware_Test_Database_Generation_For_SQL_Equivalence_Evaluation.md) · 250701 — database synthesis aimed at separating inequivalent query pairs rather than at robustness

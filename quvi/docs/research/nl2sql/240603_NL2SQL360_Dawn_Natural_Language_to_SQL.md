# The Dawn of Natural Language to SQL: Are We Fully Ready? (NL2SQL360)

**Source** VLDB 2024 · 2024-06-03 · [original](https://arxiv.org/abs/2406.01265) · Boyan Li (HKUST-GZ), Yuyu Luo (HKUST-GZ / HKUST, corresponding), Chengliang Chai (Beijing Institute of Technology), Guoliang Li (Tsinghua University), Nan Tang (HKUST-GZ / HKUST)
**Difficulty** L2 · **Verdict** CORE

## Abstract

Presents **NL2SQL360**, a multi-angle evaluation framework for testing whether NL2SQL methods are ready for production. It re-evaluates **13 LLM-based and 7 PLM-based NL2SQL methods on 2 benchmarks (Spider, BIRD) across 15 settings**, slicing results by data domain, SQL complexity, SQL characteristics, cost, latency and execution efficiency (VES). It then formalizes the NL2SQL **design space** (pre-processing / prompting / SQL-generation / post-processing) and runs a genetic-algorithm architecture search (**NL2SQL360-AAS**) over it, yielding **SuperSQL** — a hybrid that interleaves LLM- and PLM-derived modules and reaches **87% EX on the Spider test set (2nd on that leaderboard) and 62.66% EX on the BIRD test set (9th)**. The authors' claim is deliberately "competitive", not SOTA: SuperSQL is stated to surpass **all baselines within its own design space** (e.g. +5.25% over the strongest, DAILSQL(SC), on BIRD test).

## Progression
- **prev** [Text-to-SQL Empowered by Large Language Models: A Benchmark Evaluation (DAIL-SQL)](230829_DAIL_SQL_Text_to_SQL_Empowered_By_LLMs_Benchmark.md) · 230829
- **prev** [DIN-SQL: Decomposed In-Context Learning of Text-to-SQL with Self-Correction](230421_DIN_SQL_Decomposed_In_Context_Learning_Text_to_SQL.md) · 230421 — NL2SQL360 derives SuperSQL by combination search over methods DIN-SQL proposed as a single pipeline
- **next** [NL2SQL-BUGs: A Benchmark for Detecting Semantic Errors](250315_NL2SQL_BUGs_Semantic_Error_Benchmark.md) · 250315
- **next** [PolySQL: Scaling Text-to-SQL Evaluation Across SQL Dialects via Automated Backend Isomorphism](260508_Paper_PolySQL_Scaling_Text_to_SQL_Evaluation_Across_SQL_Dialects.md) · 260508
- **next** [An Efficient and Effective Evaluator for Text2SQL Models on Unseen and Unlabeled Data (FusionSQL)](260308_FusionSQL_Efficient_Evaluator_For_Text2SQL.md) · 260308
- **next** [SQLyzr: A Comprehensive Benchmark and Evaluation Platform for Text-to-SQL](260423_SQLyzr_Comprehensive_Benchmark_Evaluation_Platform_Text_to_SQL.md) · 260423 — SQLyzr adds real-workload alignment + augmentation to NL2SQL360's static multi-axis evaluation

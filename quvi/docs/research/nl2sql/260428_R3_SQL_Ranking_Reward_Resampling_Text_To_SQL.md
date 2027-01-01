# R$^3$-SQL: Ranking Reward and Resampling for Text-to-SQL

**Source** arXiv preprint · 2026-04-28 · [original](https://arxiv.org/abs/2604.25325) · Hojae Han (**ETRI**), Yeonseok Jeong, Seung-won Hwang (Seoul National University), Zhewei Yao, Yuxiong He (**Snowflake AI Research**). Han and Jeong contributed equally (arXiv HTML 404s; **ar5iv serves the full text**)
**Difficulty** L3 · **Verdict** CORE
> **Provenance.** Written from the abstract ("not mentioned at the abstract level"). The full text — 19 tables including an ablation, an overhead/latency comparison, a resampling-strategy grid, and a §7 Limitation — is on **ar5iv** (`ar5iv.labs.arxiv.org/html/2604.25325`); `arxiv.org/html/2604.25325v1` returns **404**, so the standard fetch path fails on this one and the fallback is required.

## Abstract
Modern Text-to-SQL — which generates multiple candidate SQLs and makes a final selection via ranking — has two limitations, which the paper names: **functional inconsistency** (rankers assign different scores to surface-different SQLs with identical execution results) and **bounded recall** (if the correct SQL is absent from the candidate pool, ranking cannot recover it). R³-SQL groups candidates by execution result and ranks at the group level, using a unified reward that combines pairwise preference with the pointwise utility of the best group's rank and size. It also performs selective regeneration via **agentic resampling** when the correct answer is likely absent. It achieves **75.03 EX on BIRD-dev** with consistent gains across 5 benchmarks.

⚠️ **Scope of the SOTA claim.** The paper says "a new state of the art **among methods using models with disclosed sizes**" — not "open-model SOTA" as an earlier revision of this document recorded. Table 1 splits systems into *undisclosed* (Contextual-SQL 73.50, CHASE-SQL 74.90, Agentar-Scale-SQL 74.90, XiYan-SQL 73.34, OpenSearch-SQL 69.30) and *disclosed* (R³-SQL 32B **75.03**, CSC-SQL 70B 71.69, Agentar-Scale-SQL 32B 71.12). 75.03 does top the undisclosed group too, but the authors decline to claim that, because those systems' model sizes are unknown and therefore not comparable.

**R³-SQL is a selection layer, not a generator.** All experiments rank candidates produced by **Arctic-Text2SQL-R1-32B at T=0.8** — the accuracy is what re-ranking adds on top of an existing generator, which is why it is directly comparable to a candidate-selection component rather than to an end-to-end pipeline.

## Progression
- **prev** [DPC: Training-Free Text-to-SQL Candidate Selection via Dual-Paradigm Consistency](260416_DPC_Training_Free_Text_to_SQL_Candidate_Selection.md) · 260416
- **next** [Every Step Counts: Step-Level Credit Assignment for Tool-Integrated Text-to-SQL](260506_FineStep_Step_Level_Credit_Assignment_Tool_Integrated_Text_to_SQL.md) · 260506
- **next** [FINER-SQL: Boosting Small Language Models for Text-to-SQL](260505_FINER_SQL_Boosting_Small_Language_Models_Text_to_SQL.md) · 260505

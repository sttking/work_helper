# PET-SQL: A Prompt-Enhanced Two-Round Refinement of Text-to-SQL with Cross-consistency

**Source** arXiv preprint · 2024-03-13 · [original](https://arxiv.org/abs/2403.09732) · Zhishuai Li, Xiang Wang, Jingjing Zhao, Sun Yang, Guoqing Du, Xiaoru Hu, Bin Zhang, Yuxiao Ye, Ziyue Li, Rui Zhao, Hangyu Mao
**Difficulty** L2 · **Verdict** CORE

## Abstract

To address the difficulty LLM-based Text-to-SQL systems have in handling verbose database information and complex user intent, this work proposes PET-SQL, a **two-stage framework**. **Along the NL-7 ICL prompting progression — through the four-step decomposition of [DIN-SQL (230421)](230421_DIN_SQL_Decomposed_In_Context_Learning_Text_to_SQL.md) and the three-dimensional prompt benchmarking of [DAIL-SQL (230829)](230829_DAIL_SQL_Text_to_SQL_Empowered_By_LLMs_Benchmark.md) — this work adds two axes: generate-then-refine and multi-model agreement (cross-consistency).** It introduces a **reference-enhanced representation** that includes schema information and randomly sampled cell values, retrieves question-SQL pairs as demonstrations to generate a preliminary SQL, and then performs schema linking via entity parsing to produce the final SQL. By leveraging **cross-consistency** across different LLMs as a post-refinement step, it achieves **87.6% execution accuracy** on Spider.

## Progression
- **prev** [DIN-SQL: Decomposed In-Context Learning of Text-to-SQL with Self-Correction](230421_DIN_SQL_Decomposed_In_Context_Learning_Text_to_SQL.md) · 230421
- **prev** [Text-to-SQL Empowered by Large Language Models: A Benchmark Evaluation (DAIL-SQL)](230829_DAIL_SQL_Text_to_SQL_Empowered_By_LLMs_Benchmark.md) · 230829
- **next** [ZAS-SQL: Distilling Rules from Failures for Zero-Shot Text-to-SQL](260606_Paper_ZAS_SQL_Distilling_Rules_From_Failures_For_Zero_Shot_Text_To_SQL.md) · 260606 — Positions zero-shot 87.2% against the few-shot SOTA of 87.6%

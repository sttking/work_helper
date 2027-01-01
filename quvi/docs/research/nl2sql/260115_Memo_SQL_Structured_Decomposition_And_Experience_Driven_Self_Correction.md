# Memo-SQL: Structured Decomposition and Experience-Driven Self-Correction for Training-Free NL2SQL

**Source** arXiv · 2026-01-15 · [original](https://arxiv.org/abs/2601.10011) · Zerui Yang, Weichuan Wang (City University of Hong Kong), Yanwei Xu, Wei Han, Bo Bai (Huawei Technologies), Linqi Song (City University of Hong Kong), Yudai Matsuda (City University of Hong Kong)
**Difficulty** L2 · **Verdict** CORE

## Abstract

The paper motivates itself from **two specific failures of prior work**, and each maps onto one of its two contributions:
1. **Decomposition collapse** — methods that hand decomposition wholly to the LLM *"often produce highly similar or even identical sub-question sequences across different runs,"* so test-time scaling yields near-duplicate candidates and the ensemble buys nothing. → answered by the *three fixed structured strategies × three syntactic styles*
2. **Static self-correction** — existing mechanisms *"rely on static few-shot prompts that embed fixed examples"* and *"cannot adapt to novel error types, evolving query formulations, or domain-specific schema quirks."* Prior ICL also uses **only correct examples**. → answered by the *dynamic error-fix memory*
**Where [Datalake Agent(251016)](251016_Agentic_NL2SQL_to_Reduce_Computational_Costs.md) cut tokens by 87% through agentic interaction, Memo-SQL performs retrieval-augmented self-correction from a dynamic memory of successful queries and error-fix pairs, achieving a 19× token reduction and zero-fine-tuning BIRD dev-new 68.5%.**
**Memo-SQL** is a training-free framework that generates diverse SQL candidates via three structured decomposition strategies and performs retrieval-augmented self-correction from a **dynamic memory of successful queries + error-fix pairs**. On BIRD dev-new it achieves **68.5%** execution accuracy, a zero-fine-tuning SOTA, with a **19× token reduction and 12.7× speedup** over competing methods.

## Progression
- **prev** [Solid-SQL: Enhanced Schema-linking based In-context Learning for Robust Text-to-SQL](241217_Solid_SQL_Enhanced_Schema_Linking_ICL_Robust_Text_to_SQL.md) · 241217
- **prev** [Agentic NL2SQL to Reduce Computational Costs](251016_Agentic_NL2SQL_to_Reduce_Computational_Costs.md) · 251016
- **prev** [XiYan-SQL: A Novel Multi-Generator Framework for Text-to-SQL](250707_XiYan_SQL_Multi_Generator_Framework.md) · 250707 — Memo-SQL training-free 9 candidates vs XiYan 10 candidates + learned selection model
- **prev** [Alpha-SQL: Zero-Shot Text-to-SQL using Monte Carlo Tree Search](250224_Alpha_SQL_Zero_Shot_Text_to_SQL_Using_MCTS.md) · 250224 — Memo-SQL is the direct cost attack on Alpha-SQL: equivalent accuracy at 19x fewer tokens (7,925 vs 150,344) and 12.7x lower latency via structured decomposition + experience memory
- **prev** [MAGIC: Generating Self-Correction Guideline for In-Context Text-to-SQL](240618_MAGIC_Generating_Self_Correction_Guideline_For_In_Context_Text_to_SQL.md) · 240618 — Memo-SQL retrieves individual error-fix cases from dynamic memory where MAGIC generalized reusable correction rules
- **next** [TAHOE: Text-to-SQL with Automated Hint Optimization from Experience](260610_Paper_TAHOE_Text_To_SQL_With_Automated_Hint_Optimization_From_Experience.md) · 260610
- **next** [MIRA: Evidence-Verified Repair Memory for Text-to-SQL Correction](260807_Paper_MIRA_Evidence_Verified_Repair_Memory_For_Text_To_SQL_Correction.md) · 260807 — similarity-retrieved case memory; MIRA replaces the similarity gate with a database-evidence check
- **next** [From Test-Time Scaling to Reusable Memory: Measuring Crystallization in Text-to-SQL](260807_Paper_From_Test_Time_Scaling_To_Reusable_Memory_Measuring_Crystallization_In_Text_To_SQL.md) · 260807
- **rival** [Is Long Context All You Need? Leveraging LLM's Extended Context for NL2SQL](250121_Is_Long_Context_All_You_Need_NL2SQL.md) · 250121 — the two extremes of the context-budget axis: maximal context use vs 19x token reduction via decomposition + memory
- **rival** [ReSQL: Self-Improving Framework for Reasoning-Aware Text-to-SQL Dataset Generation](260702_Paper_ReSQL_Self_Improving_Framework_For_Reasoning_Aware_Text_To_SQL_Dataset_Generation.md) · 260702 — same retrieval of past error-fix cases at correction time, opposite bet on weights: ReSQL fine-tunes and its static store's retrieval ablates to about 1pp
- **see also** [ZAS-SQL: Distilling Rules from Failures for Zero-Shot Text-to-SQL](260606_Paper_ZAS_SQL_Distilling_Rules_From_Failures_For_Zero_Shot_Text_To_SQL.md) · 260606

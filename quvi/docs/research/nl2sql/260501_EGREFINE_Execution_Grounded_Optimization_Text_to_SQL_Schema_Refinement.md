# EGREFINE: An Execution-Grounded Optimization Framework for Text-to-SQL Schema Refinement

**Source** arXiv preprint (cs.DB) · 2026-05-01 · [original](https://arxiv.org/abs/2605.00628) · Jiaqian Wang, Yutao Qi, Wenjin Hou, Yu Pang, Rui Yang
**Difficulty** L2 · **Verdict** CORE

## Abstract

Real-world database schemas mix abbreviations, ambiguous naming, legacy conventions, and the like, which destabilize the schema linking of Text-to-SQL models. EGREFINE redefines schema refinement as a **constrained optimization** problem — finding a renaming function that maximizes downstream Text-to-SQL execution accuracy while preserving query equivalence via database views. The 4-phase pipeline consists of identifying problematic columns, proposing improved names based on context, validating through execution feedback, and applying changes via views. It simultaneously guarantees column-level safety and query equivalence, and shows that the refined schema is transferable across different model architectures.

## Progression
- **prev** [CLARITY: A Framework and Benchmark for Conversational Language Ambiguity and Unanswerability in Interactive NL2SQL Systems](260424_CLARITY_Conversational_Language_Ambiguity_Unanswerability_Interactive_NL2SQL.md) · 260424
- **peer** [EviLink: Multi-Path Schema Linking with Uncertainty-Guided Evidence Acquisition for Large-Scale Text-to-SQL](260528_EviLink_Multi_Path_Schema_Linking_Uncertainty_Guided_Evidence_Acquisition.md) · 260528 · [ACE-SQL: Adaptive Co-Optimization via Empirical Credit Assignment for Text-to-SQL](260604_Paper_ACE_SQL_Adaptive_Co_Optimization_Empirical_Credit_Assignment_Text_To_SQL.md) · 260604

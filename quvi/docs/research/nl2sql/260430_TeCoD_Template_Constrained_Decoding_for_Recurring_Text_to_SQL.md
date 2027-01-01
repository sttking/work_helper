# Reliable Answers for Recurring Questions: Boosting Text-to-SQL Accuracy with Template Constrained Decoding

**Source** arXiv preprint · 2026-04-30 · [original](https://arxiv.org/abs/2604.28028) · Smit Jivani, Sarvam Maheshwari, Sunita Sarawagi — Department of Computer Science and Engineering, **Indian Institute of Technology Bombay** (funded by the SBI Foundation Hub for Data Science & Analytics at IITB)
**Difficulty** L3 · **Verdict** CORE

## Abstract

Most enterprise NL2SQL workloads see the same or similar queries recur. TeCoD (Template Constrained Decoding) converts historical NL-SQL pairs accumulated in a labeled workload into reusable templates; when a new query arrives, a fine-tuned NLI model selects the appropriate template and grammar-constrained decoding forces the LLM to follow that template. On queries that match a template, execution accuracy improves by up to 36% over in-context learning (ICL) and latency is cut by 2.2×. When no template matches, ordinary LLM generation is used as a fallback to preserve coverage.

## Progression
- **prev** [Are LLMs Overkill for Databases?: A Study on the Finiteness of SQL](260326_Are_LLMs_Overkill_For_Databases_Finiteness_SQL.md) · 260326
- **prev** [PICARD: Parsing Incrementally for Constrained Auto-Regressive Decoding from Language Models](210910_PICARD_Constrained_Auto_Regressive_Decoding.md) · 210910 — reopens the constrained-decoding line after 4y7m; PICARD is its only NL2SQL ancestor
- **next** [Cross-Dialect Generalization Without Retraining: Benchmarks and Evaluation of Schema-Derived Constrained Decoding for MLIR](260514_Paper_Cross_Dialect_Generalization_Without_Retraining_Schema_Derived_Constrained_Decoding_For_MLIR.md) · 260514
- **next** [Decode-Time Grammars: Constrained LLM Generation over a Refinement Order of Grammar Fragments](260720_Paper_Decode_Time_Grammars_Constrained_LLM_Generation_Over_A_Refinement_Order_Of_Grammar_Fragments.md) · 260720
- **next** [Semantic-aware Decoding for Diverse Text-to-SQL under Schema Ambiguity](261123_Paper_Semantic_Aware_Decoding_For_Diverse_Text_To_SQL_Under_Schema_Ambiguity.md) · 261123 — same decode-time logit intervention, used for interpretation diversity rather than validity
- **peer** [Policy-Conditioned Constrained Decoding for Column-Level Access Control in Text-to-SQL](260714_Paper_Policy_Conditioned_Constrained_Decoding_For_Column_Level_Access_Control_In_Text_To_SQL.md) · 260714 · [GRID: Grammar-Railed Decoding for Enterprise SQL Generation](260711_Paper_GRID_Grammar_Railed_Decoding_For_Enterprise_SQL_Generation.md) · 260711

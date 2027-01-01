# PICARD: Parsing Incrementally for Constrained Auto-Regressive Decoding from Language Models

**Source** EMNLP 2021 · 2021-09-10 · [original](https://arxiv.org/abs/2109.05093) · Torsten Scholak, Nathan Schucher, Dzmitry Bahdanau (ServiceNow Research, Element AI)
**Difficulty** L3 · **Verdict** CORE

## Abstract

This work addresses the problem that the free output space of a pre-trained language model frequently produces invalid code when generating a formal language such as SQL. PICARD is a constrained decoding method that rejects inadmissible tokens via incremental parsing at each step of auto-regressive decoding. Applying PICARD to a fine-tuned T5 model achieves SOTA on the Spider and CoSQL benchmarks.

## Progression
- **prev** [Towards Complex Text-to-SQL in Cross-Domain Database with Intermediate Representation (IRNet)](190520_IRNet_Complex_Text_to_SQL_Intermediate_Representation.md) · 190520
- **prev** [SmBoP: Semi-autoregressive Bottom-up Semantic Parsing](201023_SmBoP_Semi_Autoregressive_Bottom_Up_Semantic_Parsing.md) · 201023
- **next** [Natural SQL: Making SQL Easier to Infer from Natural Language Specifications (NatSQL)](210911_NatSQL_Making_SQL_Easier_To_Infer_From_Natural_Language.md) · 210911
- **next** [Improving Bash Generation in Small Language Models with Grammar-Constrained Decoding](../agent_engineering/260508_blog_nvidia_grammar_constrained_bash_generation_slm.md) · 260508
- **next** [Policy-Conditioned Constrained Decoding for Column-Level Access Control in Text-to-SQL](260714_Paper_Policy_Conditioned_Constrained_Decoding_For_Column_Level_Access_Control_In_Text_To_SQL.md) · 260714 — grammar-tracked constrained decoding, repurposed correctness->policy
- **next** [GRID: Grammar-Railed Decoding for Enterprise SQL Generation](260711_Paper_GRID_Grammar_Railed_Decoding_For_Enterprise_SQL_Generation.md) · 260711 — established constrained-decoding valid-SQL guarantee GRID re-engineers
- **next** [Cross-Dialect Generalization Without Retraining: Benchmarks and Evaluation of Schema-Derived Constrained Decoding for MLIR](260514_Paper_Cross_Dialect_Generalization_Without_Retraining_Schema_Derived_Constrained_Decoding_For_MLIR.md) · 260514
- **next** [Decode-Time Grammars: Constrained LLM Generation over a Refinement Order of Grammar Fragments](260720_Paper_Decode_Time_Grammars_Constrained_LLM_Generation_Over_A_Refinement_Order_Of_Grammar_Fragments.md) · 260720
- **next** [Beam Search, Self-Consistency, and the Limits of Inference-Time Scaling for Grammar-Constrained Text-to-SQL in Small Language Models](260826_Paper_Beam_Search_Self_Consistency_And_The_Limits_Of_Inference_Time_Scaling_For_Grammar_Constrained_Text_To_SQL.md) · 260826 — PICARD introduces grammar-constrained decoding; this holds it fixed as a control and varies only the sampling budget
- **next** [Reliable Answers for Recurring Questions: Boosting Text-to-SQL Accuracy with Template Constrained Decoding](260430_TeCoD_Template_Constrained_Decoding_for_Recurring_Text_to_SQL.md) · 260430 — reopens the constrained-decoding line after 4y7m; PICARD is its only NL2SQL ancestor

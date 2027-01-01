# ErrorLLM: Modeling SQL Errors for Text-to-SQL Refinement

**Source** arXiv · 2026-03-04 · [original](https://arxiv.org/abs/2603.03742) · Zijin Hong, Hao Chen, Zheng Yuan, Qinggang Zhang, Luyao Zhuang (Hong Kong Polytechnic University), Qing Liao (Harbin Institute of Technology, Shenzhen), Feiran Huang (Beihang University), Yangqiu Song (HKUST), Xiao Huang (Hong Kong Polytechnic University), Hao Chen (City University of Macao)
**Difficulty** L2 · **Verdict** CORE

## Abstract

This paper shows that the core bottleneck of Text-to-SQL refinement is **accurate SQL error detection**, and proposes the ErrorLLM framework, which **explicitly models errors with dedicated error tokens**. **While [SQL-of-Thought (250830)](250830_SQL_of_Thought_Multi_agentic_Text_to_SQL.md) introduced an error taxonomy of 9 categories and 31 subtypes to perform guided correction, detection and correction were not separated, so detection accuracy limited the effect of correction — a problem that remained.** Existing self-debugging is effective only on syntax errors (3% of the total), and self-correction shows low precision due to the absence of explicit error modeling. ErrorLLM adds N indexed error tokens [Err]_i to the LLM vocabulary and builds a 3-stage pipeline — **structural detection → error localization → guideline-based correction** — that classifies 12 error categories. On BIRD it achieves 55.87% → 66.23% (+18.54%) with a GPT-4o backbone, and is **the only method that improves even strong backbones without corruption**.

## Progression
- **prev** [Teaching Large Language Models to Self-Debug](230405_Self_Debugging_Teaching_LLMs_To_Self_Debug.md) · 230411
- **prev** [NL2SQL-BUGs: A Benchmark for Detecting Semantic Errors](250315_NL2SQL_BUGs_Semantic_Error_Benchmark.md) · 250315
- **prev** [SQLHD: Hallucination Detection via Two-Stage Metamorphic Testing](251224_SQLHD_Hallucination_Detection_Metamorphic_Testing.md) · 251224
- **prev** [SQL-of-Thought: Multi-agentic Text-to-SQL with Guided Error Correction](250830_SQL_of_Thought_Multi_agentic_Text_to_SQL.md) · 250830
- **prev** [RetrySQL: text-to-SQL training with retry data for self-correcting query generation](250703_RetrySQL_Text_to_SQL_Training_With_Retry_Data.md) · 250703 — ErrorLLM models error tokens explicitly; RetrySQL encodes error-correction into the training data
- **prev** [CSC-SQL: Corrective Self-Consistency in Text-to-SQL via RL](250513_CSC_SQL_Corrective_Self_Consistency_Via_RL.md) · 250513 — ErrorLLM's differentiation table positions explicit error-detection modeling against CSC-SQL's candidate-selection-based correction
- **next** [MCI-SQL: Text-to-SQL with Metadata-Complete Context and Intermediate Correction](260311_MCI_SQL_Metadata_Complete_Context_And_Intermediate_Correction.md) · 260311
- **next** [Why, Where, How: Taxonomy-guided Error Grounding for Code Repair in NL2SQL](261004_Paper_Why_Where_How_Taxonomy_Guided_Error_Grounding_For_Code_Repair_In_NL2SQL.md) · 261004 — ErrorLLM models errors as tokens and regenerates; TEG turns the error type into a masked query plus an edit instruction and beats its ErrorLLM adaptation on NL2SQL-BUGs (47.3 vs 33.6 single-error EX)
- **rival** [SafeQL: Search-based Refinement for Safe and Efficient LLM-based Text-to-SQL](260810_Paper_SafeQL_Search_Based_Refinement_For_Safe_And_Efficient_LLM_Based_Text_To_SQL.md) · 260810 — Error taxonomy vs DBMS-feedback-localized component repair
- **see also** [ReSQL: Self-Improving Framework for Reasoning-Aware Text-to-SQL Dataset Generation](260702_Paper_ReSQL_Self_Improving_Framework_For_Reasoning_Aware_Text_To_SQL_Dataset_Generation.md) · 260702

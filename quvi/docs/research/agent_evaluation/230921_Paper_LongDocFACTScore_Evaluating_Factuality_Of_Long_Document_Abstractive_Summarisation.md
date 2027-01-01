# LongDocFACTScore: Evaluating the Factuality of Long Document Abstractive Summarisation

**Source** LREC-COLING 2024 · 2023-09-21 · [original](https://arxiv.org/abs/2309.12455) · Jennifer A Bishop, Qianqian Xie, Sophia Ananiadou (Department of Computer Science, The University of Manchester)
**Difficulty** L2 · **Verdict** KEEP
- **Code & data**: https://github.com/jbshp/LongDocFACTScore

## Abstract

Evaluating factual consistency in long-document abstractive summarization is important, but traditional metrics like ROUGE cannot measure factuality, and PLM-based metrics like FactCC, QuestEval, and BARTScore are inapplicable to long source documents because their token-length limits truncate, on average, more than half of the tokens (Koh et al., 2022). The paper states three contributions: (1) **LongDocFACTScore**, a reference-free framework that lets an existing metric be applied regardless of source-document length; (2) an evaluation of how well existing automatic metrics assess factual consistency across long *and* short document datasets — the paper's framing is that this efficacy question is itself under-researched; and (3) **LongSciVerify**, a human-annotated long-document scientific dataset released with the code.

The performance claim is deliberately two-sided and should be carried that way: LongDocFACTScore **outperforms** every other metric evaluated on the *long*-document sets, and is **comparable to** (not better than) state-of-the-art metrics on *short*-document sets — the short-document result validates that the framework does not degrade the base metric, it is not a second win. On efficiency it is second fastest, behind BARTScore.

## Progression
- **prev** [QuestEval: Summarization Asks for Fact-based Evaluation](210323_Paper_QuestEval_Summarization_Asks_For_Fact_Based_Evaluation.md) · 210323 — QuestEval QA metric: highest accuracy but 160s + token-limit bound -> LongDocFACTScore retrieval keeps 8s, unbounded length
- **rival** [QAFactEval: Improved QA-Based Factual Consistency Evaluation for Summarization](211216_Paper_QAFactEval_QA_Based_Factual_Consistency_Evaluation_For_Summarization.md) · 211216 — Handling long documents: retrieval-based vs a truncation-bound QA metric
- **peer** [AlignScore: Evaluating Factual Consistency with a Unified Alignment Function](230526_Paper_AlignScore_Evaluating_Factual_Consistency_Unified_Alignment_Function.md) · 230526 · [LongSumEval: Question-Answering Based Evaluation and Feedback-Driven Refinement for Long Document Summarization](260428_Paper_LongSumEval_QA_Based_Evaluation_Feedback_Driven_Refinement_For_Long_Document_Summarization.md) · 260428
- **see also** [Stress Testing Factual Consistency Metrics for Long-Document Summarization](251110_Paper_Stress_Testing_Factual_Consistency_Metrics_Long_Document_Summarization.md) · 251110

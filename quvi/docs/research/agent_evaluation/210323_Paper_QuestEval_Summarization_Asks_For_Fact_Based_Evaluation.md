# QuestEval: Summarization Asks for Fact-based Evaluation

**Source** EMNLP 2021 · 2021-03-23 · [original](https://arxiv.org/abs/2103.12693) · Thomas Scialom, Paul-Alexis Dray, Sylvain Lamprier, Benjamin Piwowarski, Jacopo Staiano, Alex Wang, Patrick Gallinari (LIP6 Lab / CNRS, Sorbonne Université; New York University; ReciTAL Research)
**Difficulty** L2 · **Verdict** CORE

## Abstract

ROUGE, the prevailing summarization-evaluation metric, depends on reference summaries and is widely known to correlate poorly with human judgment. To address this, the paper proposes **QuestEval**, a unified framework built on QA (question answering) models. Unlike ROUGE and BERTScore, QuestEval does not require a ground-truth reference summary and operates even in a **reference-free** setting. The core idea is to use a **QG (question generation) + QA pipeline** to measure information agreement between summary↔source along two axes simultaneously: **precision** (verifying questions generated from the summary against the source — faithfulness) and **recall** (verifying questions generated from the source against the summary — information sufficiency). It further introduces a **saliency weighter** that learns which source questions matter, approximating the importance distribution without a reference. Extensive experiments show that across all four evaluation dimensions (consistency, coherence, fluency, relevance), correlation with human judgment improves substantially over ROUGE.

## Progression
- **next** [QAFactEval: Improved QA-Based Factual Consistency Evaluation for Summarization](211216_Paper_QAFactEval_QA_Based_Factual_Consistency_Evaluation_For_Summarization.md) · 211216 — QuestEval's QG+QA (precision + recall + saliency) → QAFactEval as the precision-optimized successor
- **next** [LongSumEval: Question-Answering Based Evaluation and Feedback-Driven Refinement for Long Document Summarization](260428_Paper_LongSumEval_QA_Based_Evaluation_Feedback_Driven_Refinement_For_Long_Document_Summarization.md) · 260428 — LongSumEval extends QuestEval's source-question recall to long documents + a feedback loop
- **next** [LongDocFACTScore: Evaluating the Factuality of Long Document Abstractive Summarisation](230921_Paper_LongDocFACTScore_Evaluating_Factuality_Of_Long_Document_Abstractive_Summarisation.md) · 230921 — QuestEval QA metric: highest accuracy but 160s + token-limit bound -> LongDocFACTScore retrieval keeps 8s, unbounded length
- **see also** [Sufficient Context: A New Lens on Retrieval Augmented Generation Systems](../context_memory/241109_Paper_Sufficient_Context_New_Lens_Retrieval_Augmented_Generation_Systems.md) · 241109

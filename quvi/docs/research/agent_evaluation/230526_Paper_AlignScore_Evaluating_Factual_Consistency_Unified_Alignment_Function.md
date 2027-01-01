# AlignScore: Evaluating Factual Consistency with a Unified Alignment Function

**Source** ACL 2023 · 2023-05-26 · [original](https://arxiv.org/abs/2305.16739) · Yuheng Zha, Yichi Yang, Ruichen Li, Zhiting Hu (UC San Diego)
**Difficulty** L3 · **Verdict** CORE

## Abstract

This paper proposes AlignScore, a new metric that automatically evaluates whether generated text maintains factual consistency with source information. The core idea is a single unified function that measures information alignment between any two texts, trained on 4.7M examples reformulated from 7 tasks — NLI, QA, paraphrasing, fact verification, information retrieval, semantic similarity, and summarization. Because it can directly compare the generation (claim) against the source (context) without a reference, it can evaluate factual consistency even without a ground-truth summary. Across a total of 22 datasets including the SummaC benchmark and the TRUE benchmark (19 of which were unseen during training), it substantially outperforms prior metrics, and a 355M-parameter model matches or surpasses ChatGPT- and GPT-4-based metrics.

## Progression
- **prev** [QAFactEval: Improved QA-Based Factual Consistency Evaluation for Summarization](211216_Paper_QAFactEval_QA_Based_Factual_Consistency_Evaluation_For_Summarization.md) · 211216 — AlignScore unifies NLI+QA into a single alignment function; QAFactEval demonstrates the two signals' complementarity
- **prev** [Is Summary Useful or Not? An Extrinsic Human Evaluation of Text Summaries on Downstream Tasks](230524_Paper_Is_Summary_Useful_Or_Not_Extrinsic_Human_Evaluation_Downstream_Tasks.md) · 230524
- **next** [COSMIC: Mutual Information for Task-Agnostic Summarization Evaluation](240229_Paper_COSMIC_Mutual_Information_Task_Agnostic_Summarization_Evaluation.md) · 240229
- **next** [TofuEval: Evaluating Hallucinations of LLMs on Topic-Focused Dialogue Summarization](240220_Paper_TofuEval_Evaluating_Hallucinations_LLMs_Topic_Focused_Dialogue_Summarization.md) · 240220 — benchmark chain: AlignScore 65.5% > GPT-4 63.7% on MediaSum — transferability beyond news questioned
- **rival** [G-Eval: NLG Evaluation using GPT-4 with Better Human Alignment](230329_Paper_G_Eval_NLG_Evaluation_GPT4_Better_Human_Alignment.md) · 230329 — Consistency scoring: LLM judge vs a discriminative alignment metric
- **rival** [FActScore: Fine-grained Atomic Evaluation of Factual Precision in Long Form Text Generation](230523_Paper_FActScore_Fine_Grained_Atomic_Evaluation_Factual_Precision_Long_Form_Text_Generation.md) · 230523 — fine-grained atomic precision vs holistic alignment score
- **peer** [MiniCheck: Efficient Fact-Checking of LLMs on Grounding Documents](240416_Paper_MiniCheck_Efficient_Fact_Checking_LLMs_On_Grounding_Documents.md) · 240416 · [LongDocFACTScore: Evaluating the Factuality of Long Document Abstractive Summarisation](230921_Paper_LongDocFACTScore_Evaluating_Factuality_Of_Long_Document_Abstractive_Summarisation.md) · 230921 · [FactGraph: Evaluating Factuality in Summarization with Semantic Graph Representations](220413_Paper_FactGraph_Evaluating_Factuality_In_Summarization_With_Semantic_Graph_Representations.md) · 220413
- **see also** [Stress Testing Factual Consistency Metrics for Long-Document Summarization](251110_Paper_Stress_Testing_Factual_Consistency_Metrics_Long_Document_Summarization.md) · 251110

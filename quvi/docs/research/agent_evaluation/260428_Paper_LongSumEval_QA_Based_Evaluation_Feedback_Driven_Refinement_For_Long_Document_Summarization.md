# LongSumEval: Question-Answering Based Evaluation and Feedback-Driven Refinement for Long Document Summarization

**Source** IEEE AITest 2026 · 2026-04-28 · [original](https://arxiv.org/abs/2604.25130) · Huyen Nguyen, Haoxuan Zhang, Yang Zhang, Junhua Ding, Haihua Chen
**Difficulty** L2 · **Verdict** KEEP

## Abstract

Long-document summarization evaluation is a key bottleneck in summarization research: existing metrics such as ROUGE and BERTScore correlate poorly with human judgment and offer no diagnosis of the cause of a defect or a direction for improvement. This paper proposes **LongSumEval** — a system that connects evaluation and generation into a single unified framework via QA-based structured feedback. It generates questions from the source document and measures summary quality by whether the summary can answer those questions (answerability), then converts the unanswered questions into natural-language instructions to drive self-refinement. In a meta-evaluation across 7 benchmarks it shows substantially stronger correlation with human judgment than existing metrics, and self-refinement alone — no retraining — lifts coverage by up to +83.72% and consistency by up to +47.42% **on initially low-quality summaries** (the figures the paper's own introduction quotes; unconditioned gains are far smaller, e.g. +39.71% coverage on Patent).

## Progression
- **prev** [QuestEval: Summarization Asks for Fact-based Evaluation](210323_Paper_QuestEval_Summarization_Asks_For_Fact_Based_Evaluation.md) · 210323 — LongSumEval extends QuestEval's source-question recall to long documents + a feedback loop
- **prev** [Sufficient Context: A New Lens on Retrieval Augmented Generation Systems](../context_memory/241109_Paper_Sufficient_Context_New_Lens_Retrieval_Augmented_Generation_Systems.md) · 241109 — QA-coverage extends sufficiency-as-recall (extrinsic axis ③)
- **peer** [LongDocFACTScore: Evaluating the Factuality of Long Document Abstractive Summarisation](230921_Paper_LongDocFACTScore_Evaluating_Factuality_Of_Long_Document_Abstractive_Summarisation.md) · 230921 · [Graphusion: A RAG Framework for Knowledge Graph Construction with a Global Perspective](../context_memory/241023_Paper_Graphusion_A_RAG_Framework_For_Knowledge_Graph_Construction_With_A_Global_Perspective.md) · 241023 · [KGGen: Extracting Knowledge Graphs from Plain Text with Language Models](250214_Paper_MINE_KGGen_Knowledge_Graph_Extraction_Fidelity_Benchmark.md) · 250214
- **see also** [AutoGraph-R1: End-to-End Reinforcement Learning for Knowledge Graph Construction](251017_Paper_AutoGraph_R1_End_To_End_Reinforcement_Learning_For_Knowledge_Graph_Construction.md) · 251017

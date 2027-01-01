# Sufficient Context: A New Lens on Retrieval Augmented Generation Systems

**Source** ICLR 2025 · 2024-11-09 · [original](https://arxiv.org/abs/2411.06037) · Hailey Joren (UC San Diego), Jianyi Zhang (Duke University), Chun-Sung Ferng · Da-Cheng Juan · Ankur Taly · Cyrus Rashtchian (Google)
**Difficulty** L3 · **Verdict** CORE

## Abstract

This paper presents a new lens for isolating the source of errors that arise in RAG systems: does the model fail because it cannot exploit the provided context, or is the context itself insufficient to answer the query? To this end, it formalizes the notion of **sufficient context** and proposes an LLM autorater that classifies sufficiency from only the (query, context) pair, without a gold answer. Stratifying errors by the sufficiency criterion reveals that large models (Gemini 1.5 Pro, GPT-4o, Claude 3.5 Sonnet) answer well when context is sufficient but tend to hallucinate rather than abstain when it is insufficient, whereas small models (Gemma 2, Mistral 3) frequently hallucinate or abstain even with sufficient context. Building on this finding, the paper proposes a **selective generation** method that leverages sufficient-context classification, improving the fraction of correct answers among responses by 2–10% on Gemini, GPT, and Gemma.

## Progression
- **next** [LongSumEval: Question-Answering Based Evaluation and Feedback-Driven Refinement for Long Document Summarization](../agent_evaluation/260428_Paper_LongSumEval_QA_Based_Evaluation_Feedback_Driven_Refinement_For_Long_Document_Summarization.md) · 260428 — QA-coverage extends sufficiency-as-recall (extrinsic axis ③)
- **see also** [QuestEval: Summarization Asks for Fact-based Evaluation](../agent_evaluation/210323_Paper_QuestEval_Summarization_Asks_For_Fact_Based_Evaluation.md) · 210323 · [TofuEval: Evaluating Hallucinations of LLMs on Topic-Focused Dialogue Summarization](../agent_evaluation/240220_Paper_TofuEval_Evaluating_Hallucinations_LLMs_Topic_Focused_Dialogue_Summarization.md) · 240220 · [Trust or Escalate: LLM Judges with Provable Guarantees for Human Agreement](../agent_evaluation/240725_Paper_Trust_Or_Escalate_LLM_Judges_Provable_Guarantees_Human_Agreement.md) · 240725 · [KGGen: Extracting Knowledge Graphs from Plain Text with Language Models](../agent_evaluation/250214_Paper_MINE_KGGen_Knowledge_Graph_Extraction_Fidelity_Benchmark.md) · 250214

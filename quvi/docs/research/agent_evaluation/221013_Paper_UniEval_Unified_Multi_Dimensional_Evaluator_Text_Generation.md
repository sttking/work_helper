# Towards a Unified Multi-Dimensional Evaluator for Text Generation

**Source** EMNLP 2022 · 2022-10-13 · [original](https://arxiv.org/abs/2210.07197) · Ming Zhong, Yang Liu, Da Yin, Yuning Mao, Yizhu Jiao, Pengfei Liu, Chenguang Zhu, Heng Ji, Jiawei Han (University of Illinois at Urbana-Champaign; Microsoft Cognitive Services Research; University of California, Los Angeles; Carnegie Mellon University)
**Difficulty** L3 · **Verdict** CORE

## Abstract

Automatic NLG (Natural Language Generation) evaluation has remained single-dimensional, dominated by similarity-based metrics such as BLEU and ROUGE. Human evaluation, by contrast, standardly follows a multi-dimensional paradigm that simultaneously addresses many dimensions such as coherence, fluency, and consistency. To bridge this gap, this paper proposes **UniEval** — it redefines NLG evaluation as Boolean Question Answering (QA), so that a single evaluator model receives a different yes/no question per dimension and answers it, thereby evaluating multiple dimensions in a unified way. After absorbing external knowledge from several related tasks (NLI, linguistics, self-supervised, generic QA) in an intermediate multi-task pre-training stage, it performs continual learning on per-dimension pseudo-label data to achieve zero-shot transfer to unseen dimensions and tasks. Human-judgment correlation improved by ~23% over the previous best unified evaluator on text summarization and by more than 43% on dialogue response generation.

## Progression
- **next** [Operationalising Multi-Dimensional Evaluation for Conversational Agents: A Scalable, Governed Pipeline with Selective Re-evaluation and Model Benchmarking](260713_Paper_Operationalising_Multi_Dimensional_Evaluation_For_Conversational_Agents.md) · 260713 — what-to-score ancestor; this operationalises it as governed prod infra
- **rival** [G-Eval: NLG Evaluation using GPT-4 with Better Human Alignment](230329_Paper_G_Eval_NLG_Evaluation_GPT4_Better_Human_Alignment.md) · 230329 — reference-free multi-dim eval: GPT-4 CoT judge vs Boolean-QA evaluator
- **theoretical_motivation** [Stress Testing Factual Consistency Metrics for Long-Document Summarization](251110_Paper_Stress_Testing_Factual_Consistency_Metrics_Long_Document_Summarization.md) · 251110

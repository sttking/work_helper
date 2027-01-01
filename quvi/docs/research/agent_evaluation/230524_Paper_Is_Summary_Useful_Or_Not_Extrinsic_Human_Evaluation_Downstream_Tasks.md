# Is Summary Useful or Not? An Extrinsic Human Evaluation of Text Summaries on Downstream Tasks

**Source** LREC-COLING 2024 · 2023-05-24 · [original](https://arxiv.org/abs/2305.15044) · Xiao Pu, Mingqi Gao, Xiaojun Wan (Peking University)
**Difficulty** L1 · **Verdict** CORE

## Abstract

Automatic text summarization research has relied on intrinsic quality measures such as informativeness and coherence, but this paper proposes an extrinsic human evaluation framework that directly measures a summary's **usefulness** by whether it succeeds at downstream tasks. It designs three downstream tasks — question answering (QA), text classification, and text similarity assessment — and conducts the evaluation by having human evaluators perform each task using only the summary as input, without the source text. There are two core findings: (1) summaries are useful for classification and similarity tasks, which require overall textual understanding, but less effective for QA tasks, which require grasping specific details. (2) The 14 intrinsic automatic metrics correlate highly with QA-task usefulness but poorly with classification and similarity tasks, empirically demonstrating that intrinsic metrics alone are insufficient to judge downstream usefulness.

## Progression
- **next** [AlignScore: Evaluating Factual Consistency with a Unified Alignment Function](230526_Paper_AlignScore_Evaluating_Factual_Consistency_Unified_Alignment_Function.md) · 230526
- **peer** [COSMIC: Mutual Information for Task-Agnostic Summarization Evaluation](240229_Paper_COSMIC_Mutual_Information_Task_Agnostic_Summarization_Evaluation.md) · 240229 · [Graphusion: A RAG Framework for Knowledge Graph Construction with a Global Perspective](../context_memory/241023_Paper_Graphusion_A_RAG_Framework_For_Knowledge_Graph_Construction_With_A_Global_Perspective.md) · 241023 · [AutoGraph-R1: End-to-End Reinforcement Learning for Knowledge Graph Construction](251017_Paper_AutoGraph_R1_End_To_End_Reinforcement_Learning_For_Knowledge_Graph_Construction.md) · 251017
- **see also** [G-Eval: NLG Evaluation using GPT-4 with Better Human Alignment](230329_Paper_G_Eval_NLG_Evaluation_GPT4_Better_Human_Alignment.md) · 230329

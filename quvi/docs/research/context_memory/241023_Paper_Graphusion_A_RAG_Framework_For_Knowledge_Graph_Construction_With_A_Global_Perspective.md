# Graphusion: A RAG Framework for Knowledge Graph Construction with a Global Perspective

**Source** arXiv preprint · 2024-10-23 · [original](https://arxiv.org/abs/2410.17600) · Rui Yang (Duke-NUS Medical School, Singapore), Boming Yang (University of Tokyo), Aosong Feng (Yale), Sixun Ouyang · Tianwei She · Yuang Jiang · Jinghui Lu (**Smartor Inc.**), Moritz Blum (Bielefeld), Freddy Lecue (INRIA), Irene Li (University of Tokyo, corresponding) (ar5iv serves the full text; `arxiv.org/html/…v3` 404s)
**Difficulty** L2 · **Verdict** CORE

> ⚠️ The paper's own title is "Graphusion: A RAG Framework for **Scientific** Knowledge Graph Construction with a Global Perspective". The filename and heading here drop "Scientific" — kept for id stability, but cite the full title.
- **Code**: https://anonymous.4open.science/r/CGPrompt-C9C7/ (anonymized review link)

## Abstract

Knowledge Graphs (KGs) are widely used in downstream tasks — especially question-answering (QA) — but their construction typically requires substantial effort from domain experts. Recently LLMs have been mobilized for Knowledge Graph Construction (KGC), yet most existing approaches remain at a **local perspective** — they merely extract knowledge triplets from individual sentences or documents, and the **fusion process** that merges that knowledge into a single global KG **is missing**. This paper proposes **Graphusion**, a framework that constructs a KG zero-shot from free text. It consists of three steps: Step 1 extracts seed entities via topic modeling to steer the final KG toward containing the most relevant entities; Step 2 extracts candidate triplets with an LLM; and Step 3 applies a novel fusion module that provides a **global view** of the extracted knowledge — integrating entity merging, conflict resolution, and novel triplet discovery. Graphusion scores 2.92 on entity extraction and 2.37 on relation recognition (out of 3). Furthermore, it is applied to the NLP domain and validated in an educational scenario, for which the paper introduces the expert-verified QA benchmark **TutorQA** (six tasks, 1,200 QA pairs in total). Using the KG constructed by Graphusion yields significant gains on the benchmark — for example, a **9.2% accuracy improvement** on sub-graph completion.

## Progression
- **peer** [LongSumEval: Question-Answering Based Evaluation and Feedback-Driven Refinement for Long Document Summarization](../agent_evaluation/260428_Paper_LongSumEval_QA_Based_Evaluation_Feedback_Driven_Refinement_For_Long_Document_Summarization.md) · 260428 · [Is Summary Useful or Not? An Extrinsic Human Evaluation of Text Summaries on Downstream Tasks](../agent_evaluation/230524_Paper_Is_Summary_Useful_Or_Not_Extrinsic_Human_Evaluation_Downstream_Tasks.md) · 230524

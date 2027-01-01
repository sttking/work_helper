# Self-RAG: Learning to Retrieve, Generate, and Critique through Self-Reflection

**Source** arXiv · 2023-10-17 · [original](https://arxiv.org/abs/2310.11511) · Akari Asai, Zeqiu Wu, Yizhong Wang, Avirup Sil, Hannaneh Hajishirzi (University of Washington; IBM Research)
**Difficulty** L3 · **Verdict** CORE

## Abstract

This paper proposes the **Self-RAG** framework, in which an LLM **decides on its own whether retrieval is needed, evaluates the relevance of retrieved documents, and critiques the quality of the generated answer**. Where conventional RAG is a fixed always-retrieve pipeline, Self-RAG **adaptively decides whether to retrieve**, using special **reflection tokens** that carry four self-evaluations during generation: (1) is retrieval needed, (2) are the retrieved documents relevant, (3) is the generated answer supported by them, (4) is the overall answer useful. The 7B/13B models achieve "the best performance among non-proprietary LM-based models on all tasks," with citation precision the standout margin. ⚠️ **The comparison against ChatGPT is narrower than a blanket win**: the paper's own claim is that Self-RAG "even outperforms ChatGPT in **PubHealth, PopQA, biography generations, and ASQA (Rouge and MAUVE)**" — a named list. ChatGPT still leads on **TriviaQA** (74.3 vs 69.3) and **ARC-Challenge** (75.3 vs 73.1), and Ret-ChatGPT leads on ASQA citation *recall* (76.6 vs 71.3); Self-RAG does beat Ret-ChatGPT on citation **precision** (70.3 vs 65.1), the metric measuring "whether the model-generated claim is fully supported by cited evidence."

## Progression
- **prev** [Retrieval-Augmented Generation for Knowledge-Intensive NLP Tasks](../foundations/200522_Retrieval_Augmented_Generation_For_Knowledge_Intensive_NLP_Tasks.md) · 200522
- **next** [RAGognizer: Hallucination-Aware Fine-Tuning via Detection Head Integration](260417_RAGognizer_Hallucination_Aware_Fine_Tuning_Detection_Head.md) · 260417
- **next** [Trust or Abstain? A Self-Aware RAG Approach](260520_Paper_Trust_Or_Abstain_Self_Aware_RAG_SABER.md) · 260520
- **next** [Does RAG Know When Retrieval Is Wrong? Diagnosing Context Compliance under Knowledge Conflict](260514_Paper_Does_RAG_Know_When_Retrieval_Is_Wrong_Context_Compliance_Knowledge_Conflict.md) · 260514
- **next** [CogRAG: Tackling Heterogeneous Cognitive Demands in RAG via Stratified Retrieval and Reasoning](260401_Paper_CogRAG_Tackling_Heterogeneous_Cognitive_Demands_In_RAG_Via_Stratified_Retrieval_And_Reasoning.md) · 260401 — binary learned retrieve/skip gate generalized here into an ordinal per-query demand stratum

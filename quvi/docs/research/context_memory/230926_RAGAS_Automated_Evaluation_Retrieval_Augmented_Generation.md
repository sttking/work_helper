# RAGAS: Automated Evaluation of Retrieval Augmented Generation

**Source** EACL 2024 · 2023-09-26 · [original](https://arxiv.org/abs/2309.15217) · Shahul Es, Jithin James (Exploding Gradients); Luis Espinosa-Anke (CardiffNLP, Cardiff University / AMPLYFI); Steven Schockaert (CardiffNLP, Cardiff University)
**Difficulty** L2 · **Verdict** CORE
> ⚠️ **Read this as the 2023 paper, not as the library.** RAGAS is now a widely-used open-source package whose metric set has moved well past these three (and whose implementations differ from the formulas below). §6's anachronism class applies with force here: almost everything a present-day reader "knows about RAGAS" postdates this paper.

## Abstract

This paper proposes a framework for evaluating RAG systems without ground-truth human annotation. A RAG system is composed of a retrieval module and an LLM-based generation module, but prior evaluation relied on human-annotated data, making it costly and hard to scale. RAGAS presents a metric suite that measures three dimensions reference-free — (1) the effectiveness with which retrieval identifies relevant passages (context relevance), (2) the degree to which the LLM faithfully uses the retrieved content (faithfulness), and (3) generation quality (answer relevance). This enables a fast evaluation cycle for RAG architectures.

## Progression
- **next** [GraphRAG: From Local to Global with Graph-Based RAG](240424_GraphRAG_From_Local_To_Global.md) · 240424
- **next** [Self-Preference Bias in LLM-as-a-Judge](../agent_evaluation/241029_Paper_Self_Preference_Bias_In_LLM_As_A_Judge.md) · 241029 — RAGAS names judge bias as a limitation but does not quantify it -> Self-Preference Bias measures the judge-choice effect numerically
- **next** [Why Retrieval-Augmented Generation Fails: A Graph Perspective](260513_Paper_Why_Retrieval_Augmented_Generation_Fails_Graph_Perspective.md) · 260513 — RAGAS end-to-end metrics (faithfulness/answer correctness) -> circuit-tracing attribution graph diagnoses internal information flow
- **next** [Does RAG Know When Retrieval Is Wrong? Diagnosing Context Compliance under Knowledge Conflict](260514_Paper_Does_RAG_Know_When_Retrieval_Is_Wrong_Context_Compliance_Knowledge_Conflict.md) · 260514 — RAGAS faithfulness assumes context is correct -> evaluates conflicting/wrong context, compliance-vs-resistance balance

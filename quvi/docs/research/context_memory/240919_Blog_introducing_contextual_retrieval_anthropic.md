# Introducing Contextual Retrieval

**Source** Anthropic · 2024-09-19 · [original](https://www.anthropic.com/engineering/contextual-retrieval) · Daniel Ford (Anthropic)
**Difficulty** L3 · **Verdict** CORE

## Summary
- Chunking strips the context a chunk needs to be found: "revenue grew 3% over the previous quarter" says neither which company nor when.
- Contextual Retrieval fixes it in preprocessing — Claude reads the whole document and prepends a 50–100 token situating prefix to every chunk before indexing.
- That alone cuts retrieval failure 35%, hybrid BM25 49%, reranking 67%, and prompt caching keeps the one-time cost at $1.02 per 1M document tokens.

## Progression
This post is a standalone item. As of September 2024, it is Anthropic's official engineering solution to RAG's chunk-context loss problem, and the starting point from which contextual retrieval became a baseline technique for RAG improvement. In later research, [「RAG is dead, long live agentic retrieval」](250529_Blog_llamaindex_rag_is_dead_agentic_retrieval.md) discusses a RAG paradigm shift and works such as [「BalanceRAG: Joint Risk Calibration for Cascaded RAG」](260520_Paper_BalanceRAG_Joint_Risk_Calibration_Cascaded_RAG.md) address fine-grained control of the RAG pipeline, but this post focuses on the basic preprocessing technique of chunk-level context enrichment.

- **next** [Is grep all you need? Lexical VS Semantic Search for Agents](260526_Blog_Is_Grep_All_You_Need_Lexical_Vs_Semantic_Search_For_Agents.md) · 260526 — BM25+embedding hybrid
- **next** [RAG is dead, long live agentic retrieval](250529_Blog_llamaindex_rag_is_dead_agentic_retrieval.md) · 250529 — contextual retrieval repairs chunk RAG from inside a homogeneous store; this post lifts the decision to agent-routed mode/index selection
- **next** [BalanceRAG: Joint Risk Calibration for Cascaded Retrieval-Augmented Generation](260520_Paper_BalanceRAG_Joint_Risk_Calibration_Cascaded_RAG.md) · 260520
- **next** [Fine-Tuning Embedding Models for Enterprise RAG](../model_training/250306_Fine_Tuning_Embedding_Models_Enterprise_RAG.md) · 250306
- **next** [AutoIndex: Learning Representation Programs for Retrieval](260721_Paper_AutoIndex_Learning_Representation_Programs_For_Retrieval.md) · 260721
- **peer** [VecTree-RAG: An Agentic Retrieval-Augmented Generation Framework Combining Vector and Tree Retrieval for Efficiency and Accuracy](260725_Paper_VecTree_RAG_Agentic_Vector_And_Tree_Retrieval.md) · 260725

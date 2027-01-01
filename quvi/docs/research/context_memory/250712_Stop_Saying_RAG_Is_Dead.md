# Stop Saying RAG Is Dead

**Source** Hamel Husain · 2025-07-12 · [original](https://hamel.dev/notes/llm/rag/not_dead.html) · Hamel Husain, Ben Clavié
**Difficulty** L2 · **Verdict** CORE

## Summary
- A systematic rebuttal to "RAG is dead": what died is the 2023-era naive implementation — one vector plus cosine similarity — not retrieval itself.
- Seven practitioners each take one piece: single-vector loss, BEIR's disconnect, reasoning retrievers, ColBERT late interaction, multi-representation routing, context rot, graph DBs.
- Their shared conclusion is that the future of RAG lies in better retrieval, not larger context windows.

## Progression
- **prev** [Fine-Tuning Embedding Models for Enterprise RAG](../model_training/250306_Fine_Tuning_Embedding_Models_Enterprise_RAG.md) · 250306
- **prev** [RAG is dead, long live agentic retrieval](250529_Blog_llamaindex_rag_is_dead_agentic_retrieval.md) · 250529 — agentic-retrieval declaration -> RAG-validity rebuttal (what died is the 2023 naive implementation)
- **next** [Did Filesystem Tools Kill Vector Search?](260113_Did_Filesystem_Tools_Kill_Vector_Search.md) · 260113
- **next** [Context Management for Deep Agents](260128_Context_Management_For_DeepAgents.md) · 260128
- **next** [Beyond Chunks: Why Context Engineering is the Future of RAG](250827_Facets_Context_Engineering.md) · 250827
- **next** [Why Grep Beat Embeddings in Our SWE-Bench Agent](250911_Why_Grep_Beat_Embeddings.md) · 250911
- **next** [Rethinking RAG Architecture for the Age of Agents](250911_Rethinking_RAG_Architecture_For_The_Age_Of_Agents.md) · 250911
- **next** [SemTools: Are Coding Agents All You Need?](250905_SemTools_Coding_Agents.md) · 250905 — CE-4: RAG-validity rebuttal -> CLI agent + parse/search as the no-index RAG alternative
- **next** [Context Rot: How Increasing Input Tokens Impacts LLM Performance](250714_context_rot.md) · 250714 — cross-type blog->paper: 250712 named context rot as a practitioner challenge; 250714 measures it 2 days later (diff-table + Key Points progression sentence)
- **next** [On the Theoretical Limitations of Embedding-Based Retrieval](250828_Paper_On_The_Theoretical_Limitations_Of_Embedding_Based_Retrieval.md) · 250828 — the single-vector information loss named here, proved as a dimension bound
- **see also** [A Field Guide to Rapidly Improving AI Products](../agent_evaluation/250324_blog_hamel_field_guide_rapidly_improving_ai_products.md) · 250324

# Fine-Tuning Embedding Models for Enterprise RAG: Key Insights from Glean

**Source** Jason Liu · 2025-03-06 · [original](https://jxnl.co/writing/2025/03/06/fine-tuning-embedding-models-for-enterprise-rag-lessons-from-glean/) · Jason Liu (jxnl) — ⚠️ but this is a **guest-lecture transcript** from his *Systematically Improving RAG Applications* series, and the technical substance is **Manav Rathod, software engineer at Glean**. The record credited only the host
**Difficulty** L2 · **Verdict** CORE

## Summary
- Glean fine-tunes embeddings for enterprise RAG in five stages: MLM continued pre-training, conversion into an embedding model, application-specific data, synthetic data, and user feedback.
- Enterprise retrieval is a different problem from consumer search — company jargon, heterogeneous sources, recency and authority judgments, security boundaries, and almost no labeled data.
- Semantic search is a complement rather than a replacement: traditional signals already resolve most queries, and every customer needs a model of its own instead of one shared one.

## Progression
Where [「Is Fine-Tuning Still Valuable?」](240327_Is_Fine_Tuning_Still_Valuable.md) defines the value and timing of fine-tuning and [「10 Foot Guns in Fine-Tuning and Few-Shots」](250122_10_Foot_Guns_In_Fine_Tuning_And_Few_Shots.md) catalogs the execution pitfalls, this piece presents a fine-tuning strategy and data pipeline tailored to the concrete application of enterprise RAG in the specific domain of embedding models.

- **prev** [Introducing Contextual Retrieval](../context_memory/240919_Blog_introducing_contextual_retrieval_anthropic.md) · 240919
- **prev** [Is Fine-Tuning Still Valuable?](240327_Is_Fine_Tuning_Still_Valuable.md) · 240327
- **prev** [10 Foot Guns in Fine-Tuning and Few-Shots](250122_10_Foot_Guns_In_Fine_Tuning_And_Few_Shots.md) · 250122
- **next** [Stop Saying RAG Is Dead](../context_memory/250712_Stop_Saying_RAG_Is_Dead.md) · 250712
- **next** [Why Grep Beat Embeddings in Our SWE-Bench Agent](../context_memory/250911_Why_Grep_Beat_Embeddings.md) · 250911
- **next** [Stuffing Context is not Memory, Updating Weights is](251229_stuffing_context_not_memory_updating_weights.md) · 251229
- **next** [Finding the Right Tables and Columns: A Benchmark and Corpus-Adaptive Embeddings for SQL Schema Retrieval](../nl2sql/260714_Paper_Finding_The_Right_Tables_And_Columns_Benchmark_Corpus_Adaptive_Embeddings_SQL_Schema_Retrieval.md) · 260714 — carries embedding domain-adaptation from prose RAG into schema as the corpus
- **rival** [EvoEmbedding: Evolvable Representations for Long-Context Retrieval and Agentic Memory](../context_memory/260619_Paper_EvoEmbedding_Evolvable_Representations_For_Long_Context_Retrieval_And_Agentic_Memory.md) · 260619 — A one-off domain fine-tune vs continuously updating the representation at inference time (the Q3 axis)
- **rival** [On the Theoretical Limitations of Embedding-Based Retrieval](../context_memory/250828_Paper_On_The_Theoretical_Limitations_Of_Embedding_Based_Retrieval.md) · 250828 — a limit that training on the test set itself cannot pass, against better domain training

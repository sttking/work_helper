# Is grep all you need? Lexical VS Semantic Search for Agents

**Source** LlamaIndex · 2026-05-26 · [original](https://www.llamaindex.ai/blog/is-grep-all-you-need-lexical-vs-sematic-search-for-agents) · Clelia Astra Bertelli (LlamaIndex)
**Difficulty** L2 · **Verdict** CORE
- _Note: the page's SEO `<title>` is now "grep vs. RAG: Choosing the Right Search Strategy for AI Agents"; the article H1 still matches this doc's title (including the source's own "Sematic" typo, which the URL slug preserves)._

## Summary
- LlamaIndex replies to the grep-beats-RAG argument by conceding the framing and disputing the sample: that debate assumes text files, while enterprise knowledge sits in unstructured documents.
- grep is excellent on small plain-text corpora but breaks twice at enterprise scale — it cannot read PDF, image or Office files, and millions of items bury signal in incidental matches.
- Semantic search answers with vocabulary-agnostic recall, sub-linear scaling and bounded context cost; the production answer is layout-aware parsing first, then a lexical-plus-semantic hybrid.

## Progression
Where [「Why Grep Beat Embeddings in Our SWE-Bench Agent: Lessons from Augment」](250911_Why_Grep_Beat_Embeddings.md) empirically demonstrated grep's conditional advantage on small, structured codebases, this piece complements the same debate by pinpointing where grep breaks down at the opposite boundary — enterprise-scale, unstructured corpora. It also extends the BM25+embedding hybrid prescription from [「Introducing Contextual Retrieval」](240919_Blog_introducing_contextual_retrieval_anthropic.md) down to the parsing layer, elevating "how do you even make a document readable before searching" into a precondition of hybrid retrieval.

- **prev** [Why Grep Beat Embeddings in Our SWE-Bench Agent](250911_Why_Grep_Beat_Embeddings.md) · 250911 — Empirical demonstration of grep's advantage
- **prev** [Introducing Contextual Retrieval](240919_Blog_introducing_contextual_retrieval_anthropic.md) · 240919 — BM25+embedding hybrid
- **prev** [On the Theoretical Limitations of Embedding-Based Retrieval](250828_Paper_On_The_Theoretical_Limitations_Of_Embedding_Based_Retrieval.md) · 250828 — the hybrid prescribed here is the sparse/dense direction the paper leaves to future work
- **next** [Sizing Lakebase Search: lessons from a real app and 4 million passages](261015_Blog_Sizing_Lakebase_Search_Lessons_From_A_Real_App_And_4_Million_Passages.md) · 261015 — the lexical-plus-semantic hybrid prescribed for agents, served inside the app database behind an MCP tool and sized from the vector index
- **see also** [RAG is dead, long live agentic retrieval](250529_Blog_llamaindex_rag_is_dead_agentic_retrieval.md) · 250529

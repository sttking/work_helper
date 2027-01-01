# SemTools: Are Coding Agents all you Need?

**Source** LlamaIndex · 2025-09-05 · [original](https://www.llamaindex.ai/blog/semtools-are-coding-agents-all-you-need) · Logan Markewich (LlamaIndex)
**Difficulty** L2 · **Verdict** CORE

## Summary
- A command-line agent plus the tooling already in a Unix filesystem is enough for wide-ranging document analysis at high fidelity — no RAG pipeline, no pre-built vector index.
- Adding a query-time semantic `search` tool lifts grep's literal-match ceiling: answers get more detailed and comprehensive, but both arms were equally accurate.
- The load-bearing claim is CLI access, not embeddings — Unix tooling is powerful relative to the effort of building it, and semantic search is an increment on an already-strong baseline.

## Progression
Where [Stop Saying RAG Is Dead](250712_Stop_Saying_RAG_Is_Dead.md) re-validated RAG's technical relevance against the "RAG is dead" framing, and [Facets Context Engineering](250827_Facets_Context_Engineering.md) raised context-utilization efficiency by shaping tool *responses* rather than the retrieval index, this post moves the same debate onto the tool *surface*: it removes the pre-indexing pipeline entirely and measures whether a CLI agent handed `parse` + `search` (query-time static embeddings, no vector index) can stand in for RAG across 1,000 ArXiv papers — finding that grep's literal matching is the binding limit and query-time semantic search the minimal addition that lifts it. It is the immediate empirical predecessor of the two 250911 posts that sharpen the same question from opposite sides — [Why Grep Beat Embeddings](250911_Why_Grep_Beat_Embeddings.md) (the conditions under which grep alone suffices) and [Rethinking RAG Architecture for the Age of Agents](250911_Rethinking_RAG_Architecture_For_The_Age_Of_Agents.md) (retrieval recast as a tool portfolio) — and 「Introducing SWE-Grep and SWE-Grep-Mini」 later names it as the approach it specializes into a dedicated retrieval model.

- **prev** [Stop Saying RAG Is Dead](250712_Stop_Saying_RAG_Is_Dead.md) · 250712 — CE-4: RAG-validity rebuttal -> CLI agent + parse/search as the no-index RAG alternative
- **prev** [Beyond Chunks: Why Context Engineering is the Future of RAG](250827_Facets_Context_Engineering.md) · 250827 — CE-4: shaping tool responses -> shaping the tool surface itself (parse+search on a coding agent)
- **next** [Testing if "bash is all you need"](../agent_engineering/260122_Testing_If_Bash_Is_All_You_Need.md) · 260122
- **next** [Why Grep Beat Embeddings in Our SWE-Bench Agent](250911_Why_Grep_Beat_Embeddings.md) · 250911 — CE-4: SemTools' grep synonym-blindness finding is the bound Why Grep answers from the opposite side
- **next** [Rethinking RAG Architecture for the Age of Agents](250911_Rethinking_RAG_Architecture_For_The_Age_Of_Agents.md) · 250911 — CE-4: tools-not-pipeline empirics -> RAG generalized into a tool portfolio (Sourcegraph Amp)
- **next** [Exploring Static Embedding Retrieval](260801_Blog_Exploring_Static_Embedding_Retrieval.md) · 260801 — same org's first static-embedding entry — consumed model2vec vectors at query time without questioning their structure

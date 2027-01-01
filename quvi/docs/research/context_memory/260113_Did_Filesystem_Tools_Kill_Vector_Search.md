# Did Filesystem Tools Kill Vector Search?

**Source** LlamaIndex · 2026-01-13 · [original](https://www.llamaindex.ai/blog/did-filesystem-tools-kill-vector-search) · Clelia Astra Bertelli (LlamaIndex)
**Difficulty** L2 · **Verdict** CORE

## Summary
- A LlamaIndex benchmark pits an agentic filesystem explorer against a conventional RAG pipeline, LLM-as-Judge scoring five Q&A pairs over five arXiv papers.
- fs-explorer wins on quality (accuracy 8.4 vs 6.4, relevance 9.6 vs 8.0) while RAG wins on speed (7.36s vs 11.17s), and RAG keeps that speed lead at 100 and 1000 papers.
- The conclusion is that neither replaces the other, with a decision framework on three axes: dataset size, latency requirement, and available optimization resources.

## Progression
Against the backdrop of [「Agents Filesystems Context Engineering」](251121_Agents_Filesystems_Context_Engineering.md) presenting a structural approach to using the filesystem as a context source and raising the possibility of replacing vector search, [「Stop Saying RAG Is Dead」](250712_Stop_Saying_RAG_Is_Dead.md) re-validating RAG's technical viability, and [「Rethinking RAG Architecture for the Age of Agents」](250911_Rethinking_RAG_Architecture_For_The_Age_Of_Agents.md) redefining RAG as part of an agent's tool portfolio, this work validates the trade-offs on both the RAG and agentic file-search sides through a quantitative benchmark (accuracy 8.4 vs 6.4, speed 7.36s vs 11.17s) and a scaling experiment (5→100→1000 papers).

- **prev** [Stop Saying RAG Is Dead](250712_Stop_Saying_RAG_Is_Dead.md) · 250712
- **prev** [Why Grep Beat Embeddings in Our SWE-Bench Agent](250911_Why_Grep_Beat_Embeddings.md) · 250911
- **prev** [Rethinking RAG Architecture for the Age of Agents](250911_Rethinking_RAG_Architecture_For_The_Age_Of_Agents.md) · 250911
- **prev** [How Agents Can Use Filesystems](251121_Agents_Filesystems_Context_Engineering.md) · 251121
- **theoretical_motivation** [Lessons from Studying Every Memory System — Shlok Khemani, Independent](260812_Blog_Lessons_From_Studying_Every_Memory_System_Shlok_Khemani.md) · 260812

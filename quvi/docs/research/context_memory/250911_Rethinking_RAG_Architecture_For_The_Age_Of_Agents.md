# Rethinking RAG Architecture for the Age of Agents

**Source** Individual · 2025-09-11 · [original](https://jxnl.co/writing/2025/09/11/rethinking-rag-architecture-for-the-age-of-agents/) · Jason Liu (jxnl.co), featuring Beyang Liu (Sourcegraph CTO)
**Difficulty** L2 · **Verdict** CORE
- **Format**: a speaker-series session write-up (~12-minute read) with an FAQ appendix — an interview, not an experiment; no measurements are reported anywhere

## Summary
- RAG's third era inverts context fetching: instead of a monolithic engine pushing snippets in before the call, the agent itself decides which tools to invoke.
- That inversion recasts RAG as a tool portfolio — retrieval, feedback, planning, sub-agents — molded to the model, rather than an index built ahead of time.
- Sub-agents are how you expand the context window: exploration runs in a context you can throw away wholesale, and tight model-tool coupling means the model selector goes.

## Progression
In a context where [Stop Saying RAG Is Dead](250712_Stop_Saying_RAG_Is_Dead.md) re-validates the technical relevance of RAG, [Facets Context Engineering](250827_Facets_Context_Engineering.md) raised agent context utilization through faceted design of tool responses, and [Why Grep Beat Embeddings](250911_Why_Grep_Beat_Embeddings.md) empirically demonstrated grep's conditional advantage in code search, this piece presents an architecture vision that redefines RAG itself as a tool portfolio fit for the age of agents. The line's immediately preceding empirical step is [SemTools: Are Coding Agents all you Need?](250905_SemTools_Coding_Agents.md), which showed a CLI agent handed `parse` + `search` outperforms grep-only exploration with no pre-built index at all — the concrete evidence that retrieval can be composed from tools rather than served by an engine, which this piece generalizes into Amp's tool-portfolio + sub-agent architecture.

- **prev** [Beyond Chunks: Why Context Engineering is the Future of RAG](250827_Facets_Context_Engineering.md) · 250827
- **prev** [Stop Saying RAG Is Dead](250712_Stop_Saying_RAG_Is_Dead.md) · 250712
- **prev** [RAG is dead, long live agentic retrieval](250529_Blog_llamaindex_rag_is_dead_agentic_retrieval.md) · 250529
- **prev** [SemTools: Are Coding Agents All You Need?](250905_SemTools_Coding_Agents.md) · 250905 — CE-4: tools-not-pipeline empirics -> RAG generalized into a tool portfolio (Sourcegraph Amp)
- **next** [Did Filesystem Tools Kill Vector Search?](260113_Did_Filesystem_Tools_Kill_Vector_Search.md) · 260113
- **next** [Context Management for Deep Agents](260128_Context_Management_For_DeepAgents.md) · 260128
- **peer** [Why Grep Beat Embeddings in Our SWE-Bench Agent](250911_Why_Grep_Beat_Embeddings.md) · 250911

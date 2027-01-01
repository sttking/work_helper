# Beyond Chunks: Why Context Engineering is the Future of RAG

**Source** Individual · 2025-08-27 · [original](https://jxnl.co/writing/2025/08/27/facets-context-engineering/) · Jason Liu (jxnl.co) — the first post in a series, written out of his consulting practice and `improvingrag.com` office hours; an experience report, not measurement, leaning heavily on **Anthropic's tool-development guide** throughout
**Difficulty** L2 · **Verdict** CORE

## Summary
- Chunk-retrieval RAG is unsuited to agentic systems, because in them how a tool response is structured matters as much as the information it contains.
- A 4-level progression — raw chunks, source metadata, multi-modal formatting, then facets — turns each result set into a map of the information landscape the agent can traverse.
- Facet counts expose what similarity ranking filtered out, so the agent no longer needs perfect recall on query #1; it can systematically refine instead.

## Progression
In the context where [「Stop Saying RAG Is Dead」](250712_Stop_Saying_RAG_Is_Dead.md) re-validated the conceptual viability of RAG, this post presents a practical approach that designs tool responses to be faceted, raising the efficiency of an agent's context use.

- **prev** [Stop Saying RAG Is Dead](250712_Stop_Saying_RAG_Is_Dead.md) · 250712
- **next** [Effective Context Engineering for AI Agents](250929_Effective_Context_Engineering_For_AI_Agents.md) · 250929
- **next** [Rethinking RAG Architecture for the Age of Agents](250911_Rethinking_RAG_Architecture_For_The_Age_Of_Agents.md) · 250911
- **next** [Why Grep Beat Embeddings in Our SWE-Bench Agent](250911_Why_Grep_Beat_Embeddings.md) · 250911
- **next** [SemTools: Are Coding Agents All You Need?](250905_SemTools_Coding_Agents.md) · 250905 — CE-4: shaping tool responses -> shaping the tool surface itself (parse+search on a coding agent)
- **next** [Context Engineering: A Practitioner Methodology for Structured Human-AI Collaboration](260405_Context_Engineering_Practitioner_Methodology_Structured_Human_AI_Collaboration.md) · 260405 — AECRM advances Facets from facet-level theory to an executable 5-Role methodology

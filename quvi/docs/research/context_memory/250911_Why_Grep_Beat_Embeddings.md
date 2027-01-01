# Why Grep Beat Embeddings in Our SWE-Bench Agent: Lessons from Augment

**Source** Augment · 2025-09-11 · [original](https://jxnl.co/writing/2025/09/11/why-grep-beat-embeddings-in-our-swe-bench-agent-lessons-from-augment/) · Jason Liu (jxnl.co) — a **write-up of a hosted session with Colin Flaherty**, *previously* a founding engineer at Augment and co-author of Meta's Cicero. The claims are Colin's, quoted; the framing and FAQ are Jason's.
**Difficulty** L3 · **Verdict** CORE

## Summary
- In a SWE-Bench Verified coding agent that reached the top of the leaderboard, grep and find were never the bottleneck and embedding-based retrieval added nothing.
- Persistence is the reason: an agent that retries and switches strategy on failure needs less search precision, and small structured repositories give keyword search distinctive patterns to hit.
- The conclusion is not that grep is enough but that tool quality still compounds — expose embeddings alongside grep and let the agent choose, rather than replacing either.

## Progression
In the context where [«Stop Saying RAG Is Dead»](250712_Stop_Saying_RAG_Is_Dead.md) re-validated the technical viability of RAG and [«Facets Context Engineering»](250827_Facets_Context_Engineering.md) presented a practical approach of raising context-utilization efficiency through faceted design of tool responses, this post empirically demonstrates grep's conditional advantage in code search from hands-on SWE-bench experience. Its immediate predecessor on the tool-surface axis is [«SemTools: Are Coding Agents all you Need?»](250905_SemTools_Coding_Agents.md), which six days earlier found the opposite bound — that a grep-only agent misses synonyms and needs query-time semantic search bolted on — so this post's SWE-bench result is best read as naming the boundary condition (small, structured, in-training-distribution repositories) under which that limit does not bite.

- **prev** [Stop Saying RAG Is Dead](250712_Stop_Saying_RAG_Is_Dead.md) · 250712
- **prev** [Beyond Chunks: Why Context Engineering is the Future of RAG](250827_Facets_Context_Engineering.md) · 250827
- **prev** [Fine-Tuning Embedding Models for Enterprise RAG](../model_training/250306_Fine_Tuning_Embedding_Models_Enterprise_RAG.md) · 250306
- **prev** [SemTools: Are Coding Agents All You Need?](250905_SemTools_Coding_Agents.md) · 250905 — CE-4: SemTools' grep synonym-blindness finding is the bound Why Grep answers from the opposite side
- **prev** [On the Theoretical Limitations of Embedding-Based Retrieval](250828_Paper_On_The_Theoretical_Limitations_Of_Embedding_Based_Retrieval.md) · 250828 — why lexical search escapes the single-vector bound: its dimension is the vocabulary
- **next** [Is grep all you need? Lexical VS Semantic Search for Agents](260526_Blog_Is_Grep_All_You_Need_Lexical_Vs_Semantic_Search_For_Agents.md) · 260526 — Empirical demonstration of grep's advantage
- **next** [Better tools made Copilot code review worse. Here's how we actually improved it.](../agent_engineering/260710_Blog_Better_Tools_Made_Copilot_Code_Review_Worse.md) · 260710 — Related-Posts tool-design lesson
- **next** [How Agents Can Use Filesystems](251121_Agents_Filesystems_Context_Engineering.md) · 251121
- **next** [Did Filesystem Tools Kill Vector Search?](260113_Did_Filesystem_Tools_Kill_Vector_Search.md) · 260113
- **peer** [Rethinking RAG Architecture for the Age of Agents](250911_Rethinking_RAG_Architecture_For_The_Age_Of_Agents.md) · 250911
- **theoretical_motivation** [Anthropic Engineer on the Future of Coding with AI | Thariq Shihipar](../agent_engineering/260716_Blog_Anthropic_Engineer_On_The_Future_Of_Coding_With_AI_Thariq_Shihipar.md) · 260716

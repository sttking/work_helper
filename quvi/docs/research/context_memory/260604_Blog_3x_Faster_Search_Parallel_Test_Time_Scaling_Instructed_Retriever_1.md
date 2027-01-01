# 3x Faster Search: Parallel Test-Time Scaling with Instructed-Retriever-1

**Source** Databricks · 2026-06-04 · [original](https://www.databricks.com/blog/3x-faster-search-parallel-test-time-scaling-instructed-retriever-1) · Databricks AI Research Team (Databricks)
**Difficulty** L3 · **Verdict** CORE

## Summary
- Databricks ships Instructed-Retriever-1 on the bet that sequential agentic tool-calling is the wrong place to spend test-time compute — it is high-latency and high-cost.
- The compute moves to the first retrieval instead, on two parallel axes: query/filter generation for recall, multi-pivot groupwise reranking for precision.
- The user instruction and the index's exact schema propagate through every stage, so enterprise constraints like time range, organization and document type are enforced end to end.

## Progression
This collection's agentic-retrieval line runs from [RAG is dead, long live agentic retrieval](250529_Blog_llamaindex_rag_is_dead_agentic_retrieval.md) (the agent auto-routes the retrieval mode) to 「SWE-grep / SWE-grep-mini」 (learning multi-turn fast context retrieval via RL, parallel tool use). Instructed-Retriever-1 is distinctive in this line for **building a retrieval-specialized specialist model and scaling test-time compute in parallel on both the query and reranking sides rather than in a sequential loop**. In particular, it is the exact opposite camp to [The Context Gathering Decision Process (POMDP)](260507_Paper_Context_Gathering_Decision_Process_POMDP_Framework_Agentic_Search.md), which formalized context gathering as *sequential* belief-state decision-making — a bet in the opposite direction: "reduce sequential reasoning and spend parallel compute on the first retrieval."

- **rival** [The Context Gathering Decision Process: A POMDP Framework for Agentic Search](260507_Paper_Context_Gathering_Decision_Process_POMDP_Framework_Agentic_Search.md) · 260507 — Parallel retrieval compute vs sequential belief-state accumulation
- **rival** [Scaling Test-Time Compute in Search Mode](260811_Blog_Scaling_Test_Time_Compute_In_Search_Mode.md) · 260811 — Caller-facing effort tier vs parallelizing a fixed retrieval budget
- **peer** [RAG is dead, long live agentic retrieval](250529_Blog_llamaindex_rag_is_dead_agentic_retrieval.md) · 250529 · [Less can be More: Relieving RAG Bottlenecks via Evidence Frontloading and Pressure-Adaptive Budgeting](260825_Paper_Less_Can_Be_More_Relieving_RAG_Bottlenecks_Via_Evidence_Frontloading_And_Pressure_Adaptive_Budgeting.md) · 260825
- **see also** [Beyond Similarity: Trustworthy Memory Search for Personal AI Agents](260605_Paper_Beyond_Similarity_Trustworthy_Memory_Search_Personal_AI_Agents.md) · 260605

# MemReread: Enhancing Agentic Long-Context Reasoning via Memory-Guided Rereading

**Source** arXiv preprint · 2026-05-11 · [original](https://arxiv.org/abs/2605.10268) · Baibei Ji, Xiaoyang Weng, Juntao Li, Zecheng Tang, Min Zhang (Soochow University); Yihang Lou (Peking University)
**Difficulty** L3 · **Verdict** CORE

## Abstract

In long-context reasoning, agent-memory approaches that avoid attention's quadratic complexity tend to fail at recovering indirect facts because of premature discard of information. MemReread proposes an approach that, without a separate retrieval module, **triggers question decomposition and rereading when memory is judged insufficient** to pull discarded information back from the source text. Within a reinforcement learning framework, it strengthens length-extrapolation ability while dynamically deciding the number of rereading iterations according to task difficulty. It maintains linear time complexity in context length while reporting performance gains on long-context reasoning benchmarks.

## Progression
- **prev** [MemAct: Memory as Action for Autonomous Context Curation](251014_MemAct_Memory_As_Action_Autonomous_Context_Curation.md) · 251014
- **prev** [LightThinker++: From Reasoning Compression to Memory Management](260404_LightThinkerPP_From_Reasoning_Compression_To_Memory_Management.md) · 260404
- **prev** [Escaping the Context Bottleneck: Active Context Curation for LLM Agents via Reinforcement Learning](260413_Escaping_Context_Bottleneck_Active_Context_Curation_RL.md) · 260413
- **next** [Remember Your Trace: Memory-Guided Long-Horizon Agentic Framework for Consistent and Hierarchical Repository-Level Code Documentation](260514_Paper_Remember_Your_Trace_Memory_Guided_Long_Horizon_Agentic_Framework.md) · 260514
- **next** [Improving Multi-turn Dialogue Consistency with Self-Recall Thinking](260514_Paper_Improving_Multi_turn_Dialogue_Consistency_Self_Recall_Thinking.md) · 260514
- **next** [Track, Rank, Crack: Epistemic Working Memory Scales Multi-Hop Reasoning in Language Agents](260714_Paper_Track_Rank_Crack_Epistemic_Working_Memory_Scales_Multi_Hop_Reasoning.md) · 260714 — long-context memory: reread raw vs materialize typed state
- **next** [Recursive Experiential-Working Memory Evolution for Long-Horizon Agent Harnesses](260825_Paper_Recursive_Experiential_Working_Memory_Evolution_For_Long_Horizon_Agent_Harnesses.md) · 260825 — extends memory-guided rereading into recursive experiential-working memory co-evolution
- **see also** [Just-In-Time Agent Memory with Runtime Agentic Research](260928_Paper_Just_In_Time_Agent_Memory_With_Runtime_Agentic_Research.md) · 260928
- **rival** [The Sleeping Agent: What Gist-Based Context Compression Loses and Why](260812_Paper_The_Sleeping_Agent_What_Gist_Based_Context_Compression_Loses_And_Why.md) · 260812 — recovers detail by rereading the source at query time vs. fixing the write side during consolidation
- **see also** [EvoEmbedding: Evolvable Representations for Long-Context Retrieval and Agentic Memory](260619_Paper_EvoEmbedding_Evolvable_Representations_For_Long_Context_Retrieval_And_Agentic_Memory.md) · 260619

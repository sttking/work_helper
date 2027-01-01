# Short-Term-to-Long-Term Memory Transfer for Knowledge Graphs under Partial Observability

**Source** arXiv preprint · 2026-05-21 · [original](https://arxiv.org/abs/2605.22142) · Taewoon Kim, Vincent François-Lavet, Michael Cochez
**Difficulty** L3 · **Verdict** CORE
- **Code**: `github.com/humemai/kg-memory-transfer` · funded by the **Hybrid Intelligence Center** (Dutch NWO)

## Abstract
Reinforcement learning under partial observability requires deciding "what to remember," but most memory-based approaches do not explicitly model the short-term → long-term transfer of symbolic observations. This paper formalizes this transfer process in a temporal knowledge-graph memory environment as a neuro-symbolic value-based decision problem: for each observed triple, the agent chooses whether to keep or drop it before long-term insertion. To handle the variable-size short-term buffer, it uses a shared-parameter per-item Q-learning design and a practical temporal-difference update over matched items across consecutive steps. In the RoomKG benchmark with long-term memory capacity 128, the learned transfer decisions outperform both a symbolic baseline with temporal annotation and history-based LSTM/Transformer baselines. Across the transfer-policy ablations, the lightweight local short-term-only variant is optimal, and step-level behavior analysis shows that the policy keeps navigation/query-relevant facts and discards low-value candidate facts — supporting explicit and interpretable memory decisions.

## Progression
- **prev** [AdaTKG: Adaptive Memory for Temporal Knowledge Graph Reasoning](260508_Paper_AdaTKG_Adaptive_Memory_Temporal_Knowledge_Graph_Reasoning.md) · 260508
- **next** [Neuro-Symbolic Meta-Policies for Temporal Knowledge-Graph Memory under Partial Observability](../context_memory/260720_Paper_Neuro_Symbolic_Meta_Policies_For_Temporal_Knowledge_Graph_Memory_Under_Partial_Observability.md) · 260720
- **peer** [Knowledge Graph Enhanced Memory-Augmented Retrieval for Long Context Modeling](260612_Paper_Knowledge_Graph_Enhanced_Memory_Augmented_Retrieval_For_Long_Context_Modeling.md) · 260612

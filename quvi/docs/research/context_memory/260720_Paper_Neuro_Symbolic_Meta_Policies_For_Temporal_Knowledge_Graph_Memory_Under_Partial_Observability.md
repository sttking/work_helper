# Neuro-Symbolic Meta-Policies for Temporal Knowledge-Graph Memory under Partial Observability

**Source** arXiv preprint · 2026-07-20 · [original](https://arxiv.org/abs/2607.18368) · Taewoon Kim (**HumemAI**, The Netherlands), Vincent François-Lavet (**Vrije Universiteit Amsterdam**), Michael Cochez (**ELLIS Institute Finland & Åbo Akademi University**). Only one of the three is at VU; the lead author's affiliation is a company.
**Difficulty** L3 · **Verdict** KEEP

## Abstract
Partially observable RL requires deciding **what to retain, retrieve, and forget** over time. This paper's move is to lift the decision one level: instead of learning a per-item keep/drop *value*, it learns a **meta-policy over symbolic memory heuristics** — a controller that picks *which cheap symbolic rule to apply* at each decision point, while **execution stays symbolic and inspectable**. The setting is temporal knowledge-graph memory in RoomKG, where hidden state and observations are RDF graphs and memory carries **temporal RDF triple annotations**. The model combines knowledge-graph encoding of memory contents with **three value heads — question answering, exploration, and forgetting** — yielding a controller that is adaptive *and* step-level traceable. On train/test room splits at long-term memory capacity 512, the **qualifier-aware StarE-GNN configuration achieves the best held-out performance** among the compared symbolic, neural, and neuro-symbolic systems while preserving traceability of every memory-management decision.

## Progression
- **prev** [The Context Gathering Decision Process: A POMDP Framework for Agentic Search](260507_Paper_Context_Gathering_Decision_Process_POMDP_Framework_Agentic_Search.md) · 260507
- **prev** [HAGE: Harnessing Agentic Memory via RL-Driven Weighted Graph Evolution](260511_Paper_HAGE_Harnessing_Agentic_Memory_RL_Driven_Weighted_Graph_Evolution.md) · 260511
- **prev** [Short-Term-to-Long-Term Memory Transfer for Knowledge Graphs under Partial Observability](../ontology/260521_Short_Term_To_Long_Term_Memory_Transfer_Knowledge_Graphs_Partial_Observability.md) · 260521
- **peer** [Retain or Consolidate? Budget-Dependent Operator Selection for Language Agent Memory](260720_Paper_Retain_Or_Consolidate_Budget_Dependent_Operator_Selection_Language_Agent_Memory.md) · 260720

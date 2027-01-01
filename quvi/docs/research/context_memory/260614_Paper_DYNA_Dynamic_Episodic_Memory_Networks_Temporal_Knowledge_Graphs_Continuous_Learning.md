# DYNA : Dynamic Episodic Memory Networks for Augmenting Large Language Models with Temporal Knowledge Graphs in Continuous Learning

**Source** arXiv preprint · 2026-06-14 · [original](https://arxiv.org/abs/2606.15778) · Ali Sarabadani, Mahtab Tajvidiyan (Dept. of Computer Engineering and Information Technology, **University of Qom, Iran**)
**Difficulty** L2 · **Verdict** KEEP
---

## Abstract

LLMs struggle to integrate new knowledge without forgetting, or without costly retraining. This paper proposes **DYNA** — a lightweight framework that attaches a **temporal knowledge graph** (events as nodes, temporal relations as directed, timestamped edges) to a frozen LLM. This graph operates as **external, updatable memory**. At query time, DYNA retrieves relevant nodes via **random walk and centrality measures** to augment the LLM's response. On three temporal recall tasks, DYNA reduces catastrophic forgetting by about **7%** vs. fine-tuning and improves temporal ordering by about **5%** vs. standard RAG. It shows the correlation that **the higher the graph clustering coefficient, the better the retrieval**, demonstrating that graph structure matters. Contributions: (1) episodic memory as a temporal KG, (2) retraining-free LLM augmentation, (3) graph properties as a predictor of retrieval performance.

---

## Progression
- **peer** [Chronos: Temporal-Aware Conversational Agents with Structured Event Retrieval for Long-Term Memory](260317_Chronos_Temporal_Aware_Conversational_Agents_Structured_Event_Retrieval.md) · 260317 · [MemForest: An Efficient Agent Memory System with Hierarchical Temporal Indexing](260516_MemForest_Efficient_Agent_Memory_System_Hierarchical_Temporal_Indexing.md) · 260516 · [Less Context, More Accuracy: A Bi-Temporal Memory Engine for LLM Agents Where a Lean Retrieved Context Beats the Full History](260605_Paper_Less_Context_More_Accuracy_Bi_Temporal_Memory_Engine_For_LLM_Agents.md) · 260605 · [Control-Plane Placement Shapes Forgetting: An Architectural Study of Agent Memory Across Thirteen System Configurations](260614_Paper_Control_Plane_Placement_Shapes_Forgetting_Architectural_Study_Agent_Memory.md) · 260614 · [User as Code: Executable Memory for Personalized Agents](260615_Paper_User_As_Code_Executable_Memory_Personalized_Agents.md) · 260615 · [SABET-QA: Temporal Knowledge Graph Question Answering](../ontology/260820_Paper_SABET_QA_Temporal_Knowledge_Graph_Question_Answering.md) · 260820

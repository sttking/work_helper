# Memanto: Typed Semantic Memory with Information-Theoretic Retrieval for Long-Horizon Agents

**Source** arXiv preprint (Moorcheh) · 2026-04-23 · [original](https://arxiv.org/abs/2604.22085) · Seyed Moein Abtahi, Rasa Rahnema, Hetkumar Patel, Neel Patel, Majid Fekri, Tara Khani (Moorcheh AI · EdgeAI Innovations — the paper evaluates the authors' own engine)
**Difficulty** L3 · **Verdict** CORE

## Abstract

**In the line where "ByteRover" (260402) packaged LLM-curated hierarchical context as agent-native memory, this paper removes the graph-schema maintenance cost itself and achieves sub-90ms deterministic retrieval with an ITS engine.**

As agents shift from stateless inference to persistent multi-session operation, memory has emerged as the primary architectural bottleneck of production agentic systems. Existing hybrid semantic-graph approaches impose large overhead on both ingestion and retrieval — LLM-mediated entity extraction, explicit graph-schema maintenance, and multi-query retrieval pipelines. Memanto is a universal memory layer that challenges the assumption that "knowledge-graph complexity is essential for agent memory," combining a typed semantic schema of 13 predefined memory categories, automated conflict resolution, and temporal versioning. Moorcheh's Information-Theoretic Search engine (a no-indexing semantic DB) delivers deterministic retrieval at sub-90ms latency with no ingestion delay. Scoring 89.8% on LongMemEval and 87.1% on LoCoMo, it beats every *graph*-based hybrid while achieving a single retrieval query, near-zero ingestion cost, and substantially lower operational complexity. ⚠️ It does **not** beat all hybrids: **Hindsight (reflection+vector) leads on both** — 91.4% LongMemEval and 89.6% LoCoMo. The defensible claim is "graph complexity is unnecessary," not "this is state of the art."

## Progression
- **next** [Hierarchical Long-Term Semantic Memory for LinkedIn's Hiring Agent](260429_HLTM_Hierarchical_Long_Term_Semantic_Memory_LinkedIn_Hiring_Agent.md) · 260429 — LLM-5 production/typed semantic-memory line
- **next** [From Unstructured Recall to Schema-Grounded Memory: Reliable AI Memory via Iterative, Schema-Aware Extraction](260430_Schema_Grounded_Memory_Reliable_AI_Memory_via_Iterative_Schema_Aware_Extraction.md) · 260430
- **next** [Remember Your Trace: Memory-Guided Long-Horizon Agentic Framework for Consistent and Hierarchical Repository-Level Code Documentation](260514_Paper_Remember_Your_Trace_Memory_Guided_Long_Horizon_Agentic_Framework.md) · 260514
- **next** [PREPING: Building Agent Memory without Tasks](260511_Paper_PREPING_Building_Agent_Memory_Without_Tasks.md) · 260511
- **next** [HAGE: Harnessing Agentic Memory via RL-Driven Weighted Graph Evolution](260511_Paper_HAGE_Harnessing_Agentic_Memory_RL_Driven_Weighted_Graph_Evolution.md) · 260511
- **next** [Episodic-Semantic Memory Architecture for Long-Horizon Scientific Agents](260517_Episodic_Semantic_Memory_Architecture_Long_Horizon_Scientific_Agents.md) · 260517
- **next** [DeferMem: Query-Time Evidence Distillation via Reinforcement Learning for Long-Term Memory QA](260522_Paper_DeferMem_Query_Time_Evidence_Distillation_RL_Long_Term_Memory_QA.md) · 260522
- **next** [When Should Memory Stay Silent: Measuring Memory-Use Boundaries in Memory-Augmented Conversational Agents](260605_Paper_When_Should_Memory_Stay_Silent_Measuring_Memory_Use_Boundaries_Conversational_Agents.md) · 260605
- **next** [Fortunate Recall: Ontology-Driven Memory Lifecycle Management for Persistent Coherence in LLMs](260909_Paper_Fortunate_Recall_Ontology_Driven_Memory_Lifecycle_Management_For_Persistent_Coherence_In_LLMs.md) · 260909 — typed memory layer; Fortunate Recall moves typing from retrieval into persistence/supersession and measures that typing buys calibration, not correctness
- **peer** [Memora: A Harmonic Memory Representation Balancing Abstraction and Specificity](260629_Blog_Memora_A_Harmonic_Memory_Representation_Balancing_Abstraction_And_Specificity.md) · 260629 · [Memory-Orchestrated Semantic System (MOSS): An Auditable Agentic Memory Architecture](260705_Paper_MOSS_Memory_Orchestrated_Semantic_System_Auditable_Agentic_Memory.md) · 260705 · [Oracle Agent Memory as an Enterprise Memory Substrate for Long-Horizon AI Agents](260714_Paper_Oracle_Agent_Memory_As_An_Enterprise_Memory_Substrate_For_Long_Horizon_AI_Agents.md) · 260714

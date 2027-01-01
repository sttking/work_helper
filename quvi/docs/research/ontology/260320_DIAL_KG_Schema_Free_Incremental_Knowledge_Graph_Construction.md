# DIAL-KG: Schema-Free Incremental Knowledge Graph Construction via Dynamic Schema Induction and Evolution-Intent Assessment

**Source** arXiv preprint · 2026-03-20 · [original](https://arxiv.org/abs/2603.20059) · Weidong Bao*, Yilin Wang*, Ruyu Gao, Fangling Leng, Yubin Bao (corresponding), Ge Yu — *equal contribution. **Affiliation**: Department of Computer Science and Engineering, Northeastern University, Shenyang, China. Funded by NSFC (62272093, 62137001).
**Difficulty** L3 · **Verdict** CORE

## Abstract

⚠️ **"Dialogue-driven" was wrong.** DIAL-KG is not dialogue-based at all — the input is a stream of *document batches* `B_k` (WebNLG, Wiki-NRE, and Kubernetes release logs), and "DIAL" is not glossed as dialogue anywhere in the paper. Corrected here. **Within the ON(paper)-8 progression it is the schema-free-incremental / lifecycle-governance branch of ontology-guided KG construction, and its chronological starting point.**

Conventional KG construction is **static**: single-step construction from a fixed corpus under a predefined schema, so incorporating new information requires full and expensive graph reconstruction, and the predefined schema itself limits flexibility. DIAL-KG is a **closed-loop framework orchestrated by a Meta-Knowledge Base (MKB)**, running a three-stage cycle per incoming batch: (i) **Dual-Track Extraction** — *defaults* to triple generation and *switches* to event extraction only for complex knowledge (n-ary, time-varying, state-transition), (ii) **Governance Adjudication** — evidence / logical / evolutionary-intent verification, preventing both hallucination and knowledge staleness, (iii) **Schema Evolution** — new relation and event schemas induced from validated knowledge, written to the MKB to constrain *subsequent* cycles, with the round's knowledge applied incrementally to the existing KG. Reported gains: **up to 4.7% F1 over strong schema-free LLM baselines, >98% precision on evidence-backed soft deprecations, up to 15% fewer relation types with a 1.6–2.8 point redundancy reduction.**

## Progression
- **next** [Methods for Knowledge Graph Construction from Text Collections: Development and Applications](260326_Methods_For_Knowledge_Graph_Construction_From_Text_Collections.md) · 260326
- **next** [OntoKG: Ontology-Oriented Knowledge Graph Construction with Intrinsic-Relational Routing](260403_OntoKG_Ontology_Oriented_KG_Construction_Intrinsic_Relational_Routing.md) · 260403
- **next** [Beyond Predefined Schemas: TRACE-KG for Context-Enriched Knowledge Graphs from Complex Documents](260403_TRACE_KG_Text_Driven_Schema_Context_Enriched_Knowledge_Graphs.md) · 260403
- **next** [Revisiting Catastrophic Forgetting in Continual Knowledge Graph Embedding](260421_Revisiting_Catastrophic_Forgetting_Continual_KG_Embedding.md) · 260421
- **next** [Frugal Knowledge Graph Construction with Local LLMs: A Zero-Shot Pipeline, Self-Consistency and Wisdom of Artificial Crowds](260413_Frugal_KG_Construction_Local_LLMs_Zero_Shot.md) · 260413
- **next** [Knowledge Graph Re-engineering Along the Ontological Continuum (extended version)](260521_Knowledge_Graph_Re_engineering_Along_The_Ontological_Continuum.md) · 260521
- **next** [Format-Constraint Coupling in Knowledge Graph Construction from Statistical Tables](260521_Format_Constraint_Coupling_Knowledge_Graph_Construction_Statistical_Tables.md) · 260521
- **rival** [OPINE-World: Programmatic World Modeling with Ontology-error-Prioritized Interactive Exploration](260701_Paper_OPINE_World_Programmatic_World_Modeling_Ontology_Error_Prioritized_Interactive_Exploration.md) · 260701 — ON-8 static-source induction (dialogue logs); OPINE induces the ontology from environment interaction instead
- **rival** [An Ontology-Guided, Deduplication-Aware Extraction Layer for Knowledge Graph Construction from Heterogeneous Documents](260722_Paper_Ontology_Guided_Deduplication_Aware_Extraction_Layer_KG_Construction_Heterogeneous_Documents.md) · 260722 — schema-free incremental accretion vs schema-bound live-stream conformance gate

# OntoKG: Ontology-Oriented Knowledge Graph Construction with Intrinsic-Relational Routing

**Source** arXiv · 2026-04-03 · [original](https://arxiv.org/abs/2604.02618) · Yitao Li, Zhanlin Liu, Anuranjan Pandey, Muni Srikanth (all **ProRata.ai**)
**Difficulty** L3 · **Verdict** CORE

## Abstract

**Building on the foundation where [DIAL-KG(260320)](260320_DIAL_KG_Schema_Free_Incremental_Knowledge_Graph_Construction.md) provided the schema-free starting point of the ON(paper)-8 progression line via dialogue-driven incremental KG construction, OntoKG shifts the paradigm to an ontology-oriented approach that pre-designs the schema decision — not as a by-product of graph construction but for ontology analysis, entity disambiguation, and domain customization — and formalizes a 94-module schema via intrinsic-relational routing.**

Organizing a large-scale knowledge graph into a typed property graph requires structural decisions — which entities become nodes, which properties become edges, and what schema governs them. Existing approaches embed these decisions in pipeline code or extract relations ad hoc, producing a schema that is tightly coupled to the construction process and hard to reuse for downstream ontology-level tasks. This paper presents an ontology-oriented approach that designs the schema from the start — not as a by-product of graph construction but for ontology analysis, entity disambiguation, domain customization, and LLM-guided extraction. The core mechanism is intrinsic-relational routing, which classifies every property as intrinsic or relational and routes it to the corresponding schema module. This routing produces a declarative schema that is portable across storage backends and independently reusable.

The approach is validated by applying it to the January 2026 Wikidata dump. A rule-based cleaning stage identifies a core set of 34.6M entities from the full dump, and iterative intrinsic-relational routing assigns each property to one of 94 modules organized into 8 categories. With tool-augmented LLM assistance and human review, the schema achieves 93.3% category coverage and 98.0% module assignment among classified entities. Exporting this schema produces a property graph of 34.0M nodes and 61.2M edges across 38 relationship types. The ontology-oriented claim is validated through five applications that consume the schema independently of the construction pipeline: ontology structure analysis, benchmark annotation auditing, entity disambiguation, domain customization, and LLM-guided extraction.

## Progression
- **prev** [Methods for Knowledge Graph Construction from Text Collections: Development and Applications](260326_Methods_For_Knowledge_Graph_Construction_From_Text_Collections.md) · 260326
- **prev** [DIAL-KG: Schema-Free Incremental Knowledge Graph Construction via Dynamic Schema Induction and Evolution-Intent Assessment](260320_DIAL_KG_Schema_Free_Incremental_Knowledge_Graph_Construction.md) · 260320
- **next** [Schema-Aware Planning and Hybrid Knowledge Toolset for Reliable Knowledge Graph Triple Verification](260405_SHARP_Schema_Aware_Planning_Hybrid_Knowledge_KG_Triple_Verification.md) · 260405
- **next** [Frugal Knowledge Graph Construction with Local LLMs: A Zero-Shot Pipeline, Self-Consistency and Wisdom of Artificial Crowds](260413_Frugal_KG_Construction_Local_LLMs_Zero_Shot.md) · 260413
- **next** [Knowledge Graph Re-engineering Along the Ontological Continuum (extended version)](260521_Knowledge_Graph_Re_engineering_Along_The_Ontological_Continuum.md) · 260521
- **next** [Format-Constraint Coupling in Knowledge Graph Construction from Statistical Tables](260521_Format_Constraint_Coupling_Knowledge_Graph_Construction_Statistical_Tables.md) · 260521

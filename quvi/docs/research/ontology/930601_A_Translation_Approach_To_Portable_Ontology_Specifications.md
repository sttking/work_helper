# A Translation Approach to Portable Ontology Specifications

**Source** Knowledge Acquisition · 1993-06-01 · [original](https://tomgruber.org/writing/ontolingua-kaj-1993/) · Thomas R. Gruber (Stanford University, Knowledge Systems Laboratory)
**Difficulty** L4 · **Verdict** STAR

## Abstract
To support the sharing and reuse of formal knowledge across AI systems, this paper proposes a mechanism for defining a shared vocabulary independently of the representation system. **Ontolingua** translates definitions written in a standard predicate-logic format (KIF) into specialized representations — the implemented back-ends at the time of writing are **Loom** (a KL-ONE-style system), **Epikit** (a predicate-calculus language descended from MRS), **Algernon** (a frame system based on Access-Limited Logic), a **generic class/slot syntax** for simple frame systems, and **pure KIF** in canonical form. The paper notes that translators into CycL, KEE, and EXPRESS "would be relatively simple to write" but does not claim them as built. The key contributions are (1) defining an ontology as *"an explicit specification of a conceptualization"*, (2) an architecture that translates a highly expressive source language into constrained target languages while preserving declarative content, and (3) the design of the **Frame Ontology** that serves as the common basis for translation. It is the most-cited paper in the history of the Knowledge Acquisition journal / IJHCS.

## Progression
- **next** [Ontology Development 101: A Guide to Creating Your First Ontology](010301_blog_ontology_development_101.md) · 010301
- **next** [The Semantic Web](010501_blog_the_semantic_web_berners_lee.md) · 010501
- **next** [Construction of Engineering Ontologies for Knowledge Sharing and Reuse](970905_Construction_Of_Engineering_Ontologies_For_Knowledge_Sharing_And_Reuse.md) · 970905
- **next** [Formal Ontology and Information Systems](980601_Formal_Ontology_And_Information_Systems.md) · 980601
- **next** [gUFO: A Gentle Foundational Ontology for Semantic Web Knowledge Graphs](260321_gUFO_Gentle_Foundational_Ontology_Semantic_Web_Knowledge_Graphs.md) · 260321 — Gruber's foundational ontology → gUFO (its successor in the LLM era)
- **next** [SpecNFS: A Challenge Dataset Towards Extracting Formal Models from Natural Language Specifications](220620_Paper_SpecNFS_Challenge_Dataset_Extracting_Formal_Models_From_Natural_Language_Specifications.md) · 220620 — SpecIR is a concrete instance of Gruber's 'formal specification of a conceptualization' — a portable, system-agnostic formal spec of the NFS domain, auto-extracted from prose
- **rival** [Ontology is Overrated: Categories, Links, and Tags](050401_Blog_Ontology_Is_Overrated_Categories_Links_And_Tags.md) · 050401 — Gruber's formal ontology (top-down) ↔ Shirky's emergent folksonomy (bottom-up) — opposing camps
- **empirical_backup** [Metacrap: Putting the Torch to the Seven Straw-Men of the Meta-Utopia](010826_Blog_Metacrap_Seven_Straw_Men_Of_The_Meta_Utopia.md) · 010826
- **see also** [Cyc — Douglas Lenat's 40-Year History of Symbolic AGI Failure](../foundations/250401_Blog_Cyc_The_Failure_Of_Symbolic_AI_Knowledge_Base.md) · 250401

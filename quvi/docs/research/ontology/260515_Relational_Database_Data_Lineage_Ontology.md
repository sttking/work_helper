# Relational Database Data Lineage Ontology

**Source** arXiv preprint · 2026-05-15 · [original](https://arxiv.org/abs/2605.16068) · Jakub Dutkiewicz, Paweł Misiorek, Robert Wrembel (Poznań University of Technology, Poland)
**Difficulty** L2 · **Verdict** KEEP
- **Artifacts**: ontology + experiment code public — `github.com/dudenzz/lineage`, ontology at `ontology/rddl-ontology.ttl`

## Abstract
Proposes a new ontology for data lineage (data provenance and ancestry) in relational databases. It extends prior KG-based lineage discovery research by adding concepts that capture the structural, semantic, and transformation characteristics of relational data, thereby providing a richer and more expressive semantic representation. The core idea is to use a KG to discover lineage links even when the dependencies between database objects are incomplete or missing. The baseline ontology and the new ontology are compared and evaluated with a path-embedding-based graph neural network, showing improvements in the AUC and Hits@10 metrics for lineage link prediction.

## Progression
- **prev** [Building with AIP: Data Tools for RAG/OAG](240207_Building_With_AIP_Data_Tools_RAG_OAG.md) · 240207
- **prev** [Publication and Maintenance of Relational Data in Enterprise Knowledge Graphs](260304_Publication_Maintenance_Relational_Data_Enterprise_Knowledge_Graphs.md) · 260304

# AutoOntic: Automatic Ontology Induction from Text for Knowledge Graph Construction

**Source** arXiv preprint · 2026-11-11 · [original](https://arxiv.org/abs/2611.15467) · Alla Chepurova, Aydar Bulatov, Mikhail Burtsev, Yuri Kuratov
**Difficulty** L2 · **Verdict** KEEP
**Source access** Only the arXiv abstract page was read; claims below are the abstract's and the full paper is unverified.

## Abstract

Graph-based retrieval-augmented generation depends on the quality of the knowledge graph it retrieves over, yet schema-free LLM extraction pipelines typically yield flat graphs: deduplicated entities and relations with no type hierarchy and no domain/range constraints. AutoOntic is a pipeline that builds an ontology from text by canonicalizing open-vocabulary entity types and relations, inducing a hierarchy over the canonicalized types, and mining relation-level domain and range constraints. Hierarchy induction prioritizes types using corpus-derived relation-argument profiles and places them through local, LLM-adjudicated parent/child checks, so a newly inserted type can trigger reassignment of existing parent-child links. The resulting hierarchy constrains entity deduplication and supports the domain/range induction. For intrinsic evaluation the authors introduce a reference-based protocol that classifies induced types as exact, broader, narrower or unrelated to the reference domain and range classes. On the Wikidata-TekGen and DBpedia-WebNLG subsets of Text2KGBench, over 90% of induced endpoint types are semantically aligned with the reference across two LLM backbones, about half matching exactly and most remaining differences being granularity. On MINE, knowledge graphs organized with an AutoOntic ontology reach 88% retrieval accuracy.

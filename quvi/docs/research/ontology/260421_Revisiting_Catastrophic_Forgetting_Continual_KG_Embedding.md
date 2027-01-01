# Revisiting Catastrophic Forgetting in Continual Knowledge Graph Embedding

**Source** arXiv preprint · 2026-04-21 · [original](https://arxiv.org/abs/2604.19401) · Gerard Pons (corresponding), Carlos Escolano, Besim Bilalli, Anna Queralt
**Difficulty** L2 · **Verdict** CORE
- **Code**: https://github.com/gerardponsrecasens/RevisitingCKGE

## Abstract

When Knowledge Graph Embedding is trained in a continual setting, **entity interference** arises in which the embeddings of newly added entities perturb the predictions for existing entities, yet existing evaluation protocols do not measure this explicitly. This paper quantifies that omission — showing that **current CKGE evaluation can overestimate method performance by up to 25%** (especially when the entity-growth magnitude is large). The authors propose a **corrected evaluation protocol that accounts for entity interference** along with a metric dedicated to catastrophic forgetting, and they analyze how CKGE methods and KGE models are affected by the **two** sources of forgetting. This has direct implications for systems that operate an ontology/semantic-layer incrementally — a "performance gain" may in fact be evaluation noise.

⚠️ *Terminology corrected throughout. The paper's two sources are **representation drift** (§3.2) and **entity interference** (§3.3). `parameter drift` returns **0 occurrences** — the earlier revision renamed the first source and carried that name into the QUVI mapping, which made the doc uncitable against its own source. There is no third source: `loss landscape` **0**. (Stability-vs-plasticity does appear, once, but as a finding about *KGE model families* in RQ4, not as a forgetting source.)*

## Progression
- **prev** [DIAL-KG: Schema-Free Incremental Knowledge Graph Construction via Dynamic Schema Induction and Evolution-Intent Assessment](260320_DIAL_KG_Schema_Free_Incremental_Knowledge_Graph_Construction.md) · 260320

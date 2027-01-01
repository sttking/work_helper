# Abstractions of Queries in Ontology-Based Data Access

**Source** arXiv preprint · 2026-06-23 · [original](https://arxiv.org/abs/2606.24618) · Michel Leclère, Marie-Laure Mugnier, Guillaume Pérution-Kihli — **LIRMM, Inria, University of Montpellier, CNRS**, Montpellier, France
**Difficulty** L3 · **Verdict** CORE

## Abstract

In Ontology-Based Data Access (OBDA), multiple heterogeneous data sources are integrated into a single ontology via mappings. This paper addresses **query abstraction** — translating a query over a source schema *up* to the ontology layer, the reverse of the usual OBDA rewriting direction — in a setting based on existential rules (TGDs) and certain-answer semantics.

⚠️ **Attribution.** The two weakened notions are **not this paper's**: "Since a perfect abstraction of a UCQ may not exist, **Cima et al. introduced** minimally complete and maximally sound abstractions, which respectively provide a **minimal superset** and a **maximal subset** of answers." Query abstraction itself is described as a topic that "began to be investigated only recently." This paper's contributions are (1) a query language `UCQ^{≠,C}` and its complexity, (2) proof that it expresses minimally-complete (hence perfect) abstractions, and (3) a characterization of maximally-sound abstractions via **maximum recovery** from data exchange.

⚠️ **What minimal/maximal actually mean.** They are **language-relative**: "minimality and maximality are with respect to the set of queries definable in some target query language (e.g., UCQ)." So "minimally complete" is not an absolute full-recall guarantee — it is the tightest superset *expressible in the chosen language*, and a richer language can yield a strictly better one. That is precisely the paper's lever: chasing `Q_S` with the mapping gives a UCQ that is minimally complete among UCQs, but "`Q_S` may have a **better** ℳ-abstraction… in the `UCQ^{≠,C}` class." The paper's strongest result is that `UCQ^{≠,C}` achieves minimality with respect to **all possible ontological queries in any language** (answered under certain-answer semantics), not merely against UCQs — and that it is a **minimal** language with that property.

## Progression
- **next** [Tractable Query Answering under Epistemic Confidentiality Policies in DL Ontologies (extended version)](260718_Paper_Tractable_Query_Answering_Under_Epistemic_Confidentiality_Policies_In_DL_Ontologies.md) · 260718 — sound/complete OBDA rewriting extended with a confidentiality policy compiled into it
- **peer** [Modernizing the Semantic Layer Spec](260121_Blog_Modernizing_The_Semantic_Layer_Spec.md) · 260121 · 「Fuzzy Quantification over OWL Ontologies and Knowledge Graphs」 · 260624 · [Recovering Explanations from Transformed Rule-Based Ontologies](260731_Paper_Recovering_Explanations_From_Transformed_Rule_Based_Ontologies.md) · 260731 · [Rewriting Ontology-Mediated Property Graph Queries into GQL](260820_Paper_Rewriting_Ontology_Mediated_Property_Graph_Queries_Into_GQL.md) · 260820

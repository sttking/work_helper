# Recovering Explanations from Transformed Rule-Based Ontologies

**Source** arXiv preprint · 2026-07-31 · [original](https://arxiv.org/abs/2608.06399) · Alex Ivliev, Markus Krötzsch, Maximilian Marx (affiliations not listed on the arXiv abstract page; the authors' Datalog-reasoner line is associated with TU Dresden / Knowledge-Based Systems)
**Difficulty** L4 · **Verdict** CORE
- **Source access**: arXiv abstract page only (no PDF read). The abstract states the problem, the complexity result and the existence of two proof-transformation languages, but names neither the complexity class nor the two languages — The body below is therefore a structural reconstruction and the specific bounds are **unverified**.

## Abstract

Datalog rules are routinely used to define ontologies over knowledge graphs, and rule reasoners routinely **rewrite those rules** into a form that evaluates more efficiently — magic sets, rule unfolding, predicate specialization, subsumption elimination, and so on. These transformations are **fact-preserving but not derivation-preserving**: the set of entailed facts is unchanged, while the structure of the underlying derivations is not. The practical consequence is that a proof tree under the *rewritten* rules explains why a fact holds only in the vocabulary of the optimizer, and does not readily yield an explanation in terms of the rules the modeller actually wrote. This paper studies the problem of constructing, from a proof of entailment under the rewritten rules, a corresponding proof under the **original** rules. It establishes the **computational complexity** of that construction and identifies **two practically relevant languages** for specifying proof transformations.

## Progression
- **peer** [Abstractions of Queries in Ontology-Based Data Access](260623_Paper_Abstractions_Of_Queries_In_Ontology_Based_Data_Access.md) · 260623 · [Tractable Query Answering under Epistemic Confidentiality Policies in DL Ontologies (extended version)](260718_Paper_Tractable_Query_Answering_Under_Epistemic_Confidentiality_Policies_In_DL_Ontologies.md) · 260718 · [A Rule-Based Approach to Specifying Preferences over Conflicting Facts and Querying Inconsistent Knowledge Bases](250811_Paper_Rule_Based_Preferences_Over_Conflicting_Facts_Querying_Inconsistent_Knowledge_Bases.md) · 250811

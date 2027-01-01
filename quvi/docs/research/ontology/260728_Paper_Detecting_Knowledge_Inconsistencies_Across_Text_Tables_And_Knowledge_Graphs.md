# Detecting Knowledge Inconsistencies Across Text, Tables, and Knowledge Graphs

**Source** arXiv preprint · 2026-07-28 · [original](https://arxiv.org/abs/2607.25959) · Fanfu Wei (corresponding), Thibault Ehrhart, Raphaël Troncy — **EURECOM, France**. Supported by the ANR **ECLADATTA** project (ANR-22-CE23-0020), which is also the GitHub org name.
**Difficulty** L3 · **Verdict** CORE

## Abstract

Wikipedia and Wikidata are deeply connected but their knowledge is scattered across three modalities — prose text, tables, and a knowledge graph — and these are the substrate for LLM pre-training and RAG alike. The practical question the paper poses is: **when the modalities disagree, how do we detect and explain the conflict?** It frames this as *modality-level inconsistency detection* and contributes two things. First, a **taxonomy of cross-modal inconsistencies** covering information-granularity differences, direct conflicts, temporal changes, and KG incompleteness. Second, **KONTRAST**, an automatic framework that uses Text-to-SPARQL plus LLM reasoning to compare table-derived answers against KG evidence and categorize the resulting disagreement. Experiments over several Table-QA datasets find cross-modal inconsistencies are common and informative — they surface not only genuine knowledge conflicts but also missing KG structure and temporal mismatches — while being bounded by Text-to-SPARQL errors and noise. The analysis argues the three modalities can **complement and correct one another** through systematic comparison. Code and data: https://github.com/ECLADATTA/KONTRAST.

## Progression
- **prev** [A Rule-Based Approach to Specifying Preferences over Conflicting Facts and Querying Inconsistent Knowledge Bases](250811_Paper_Rule_Based_Preferences_Over_Conflicting_Facts_Querying_Inconsistent_Knowledge_Bases.md) · 250811 — repair semantics assume conflicts given; this finds them
- **peer** [KGCQual: An Interpretable Framework for Evaluating the Knowledge Graph Construction Quality from Text](260711_Paper_KGCQual_An_Interpretable_Framework_For_Evaluating_The_Knowledge_Graph_Construction_Quality_From_Text.md) · 260711
- **see also** [Provenance-Enhanced Statements in Knowledge Graphs](260613_Paper_Provenance_Enhanced_Statements_In_Knowledge_Graphs.md) · 260613

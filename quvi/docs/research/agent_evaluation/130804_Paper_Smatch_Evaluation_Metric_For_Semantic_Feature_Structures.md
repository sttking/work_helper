# Smatch: an Evaluation Metric for Semantic Feature Structures

**Source** ACL 2013 · 2013-08-04 · [original](https://aclanthology.org/P13-2131/) · Shu Cai, Kevin Knight (University of Southern California / Information Sciences Institute, USC/ISI)
**Difficulty** L2 · **Verdict** CORE
- **Code**: https://github.com/snowblink14/smatch

## Abstract

This work proposes **Smatch** (Semantic match), an evaluation metric that measures how similar two semantic feature structures (structures that represent meaning as variables and relations, prototypically AMR — Abstract Meaning Representation) are. The core difficulty is that two representations may carry the same meaning yet have different internal **node** (variable) names — so a simple string comparison or exact-match cannot measure semantic equivalence. Smatch decomposes each meaning representation into a set of logical **triple**s (relation, instance, attribute), then searches for the optimal correspondence (**alignment**) between the nodes of the two graphs to maximize the number of triples that match under that correspondence. Finding the optimal alignment is NP-complete, so the authors use a hill-climbing approximate search with random restarts. The final score is the **F-score**, the harmonic mean of precision/recall over the matched triples. Smatch can quantify inter-annotator agreement and can compare system output against a gold representation, and it subsequently became the de facto standard evaluation metric for AMR parsing.

## Progression
- **next** [FactGraph: Evaluating Factuality in Summarization with Semantic Graph Representations](220413_Paper_FactGraph_Evaluating_Factuality_In_Summarization_With_Semantic_Graph_Representations.md) · 220413 — Smatch AMR graph-match(2013) → FactGraph AMR factuality(2022)
- **see also** [KGGen: Extracting Knowledge Graphs from Plain Text with Language Models](250214_Paper_MINE_KGGen_Knowledge_Graph_Extraction_Fidelity_Benchmark.md) · 250214

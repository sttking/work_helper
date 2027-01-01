# Compositional Chain-of-Relations for Faithful Knowledge Graph Question Answering with Large Language Models

**Source** arXiv preprint · 2026-08-24 · [original](https://arxiv.org/abs/2608.22762) · Chenhui Liu, Jianpeng Zhou, Jiahai Wang (affiliations not listed on the arXiv abstract page)
**Difficulty** L2 · **Verdict** KEEP
- **Source access**: arXiv abstract page only (no PDF read). The abstract gives the two diagnosed failure modes, the relation-centric reframing, the two-chain design and the evaluation footprint. **Unverified**: which four KGQA benchmarks, the accuracy and faithfulness numbers, how the two relation chains are constructed and composed, the efficiency measurements, and any ablation.

## Abstract

Knowledge graph question answering for multi-hop reasoning is currently dominated by agent-based approaches that suffer two related failures: **unreliable entity pruning** — candidate entities are dropped at each hop by a heuristic that can discard the answer — and **ungrounded constraint handling**, where constraints in the question are checked against the LLM's internal knowledge rather than verified against the graph. **Compositional Chain-of-Relations (CCoR)** shifts the exploration paradigm from **entity-centric to relation-centric**: it grounds both candidate retrieval and constraint verification in the knowledge graph using **two relation chains**, so that the search is composed end-to-end over relations and entity pruning is never performed at all. Across **four KGQA benchmarks** the method improves accuracy, faithfulness and efficiency, with the gains reported as notably stronger on complex queries.

## Progression
- **peer** 「Ontology-Guided Evidence Path Inference for Multi-hop Knowledge Graph Question Answering」 · 260626 · [Learning Chain Of Thoughts Prompts for Predicting Entities, Relations, and even Literals on Knowledge Graphs](260414_RALP_Learning_CoT_Prompts_Knowledge_Graph_Link_Prediction.md) · 260414 · [RSF-GLLM: Bridging the Semantic Gap in Multi-Hop Knowledge Graph QA via Recurrent Soft-Flow and Decoupled LLM Generation](260707_Paper_RSF_GLLM_Bridging_Semantic_Gap_Multi_Hop_KGQA_Recurrent_Soft_Flow.md) · 260707

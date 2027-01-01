# Learning Chain Of Thoughts Prompts for Predicting Entities, Relations, and even Literals on Knowledge Graphs

**Source** arXiv · 2026-04-14 · [original](https://arxiv.org/abs/2604.12651) · Alkid Baci, Luke Friedrichs, Caglar Demir, N'Dah Jean Kouagou, Axel-Cyrille Ngonga Ngomo
**Difficulty** L2 · **Verdict** CORE
- **Code**: open-sourced implementation, training and evaluation pipeline (released per the abstract)

## Abstract
**Following KG-Hopper (2026-03), which learned multi-hop KG reasoning for a small LLM via RL, this paper presents an approach that solves the unseen-entity/relation/literal problem — a limitation of KG embedding — via prompt learning + CoT.**

Knowledge graph embedding models excel at link prediction, but struggle to generalize to unseen entities, relations, and especially literals (numeric/string attribute values), limiting their use on dynamic and heterogeneous graphs. RALP redefines link prediction as a prompt-learning problem and learns a string-based chain-of-thought prompt as the scoring function for triples. Via Bayesian Optimization (the MIPRO algorithm), it searches for effective prompts with fewer than 30 training examples and without gradient access. At inference, it predicts the missing entity, relation, or entire triple and assigns a confidence score. It achieves over 5% MRR improvement over SOTA KGE models, and over 88% Jaccard similarity on OWL reasoning tasks involving complex class expressions.

## Progression
- **peer** [Compositional Chain-of-Relations for Faithful Knowledge Graph Question Answering with Large Language Models](260824_Paper_Compositional_Chain_Of_Relations_For_Faithful_Knowledge_Graph_Question_Answering.md) · 260824

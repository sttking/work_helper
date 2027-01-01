# A phenotype-driven and evidence-governed framework for knowledge graph enrichment and hypotheses discovery in population data

**Source** arXiv preprint · 2026-04-18 · [original](https://arxiv.org/abs/2604.16982) · Adela Bâra, Simona-Vasilica Oprea — **Department of Economic Informatics and Cybernetics, Bucharest University of Economic Studies**, Romania (both authors; Oprea corresponding). Funded by UEFISCDI **COFUND-DUT-OPEN4CEC-1** under the EU Driving Urban Transitions Partnership
**Difficulty** L3 · **Verdict** CORE

## Abstract

Existing KG construction approaches are confirmatory — they focus on recovering known relations and are weak at identifying new or context-dependent nodes. This paper shifts the paradigm to hypothesis discovery and controlled KG expansion via a phenotype-driven, evidence-governed framework. It combines GNN (phenotype discovery), causal inference, probabilistic reasoning, and LLM (hypothesis generation and claim extraction) into a unified pipeline. It prioritizes relations that are structurally supported in the data yet underexplored in the literature. KG expansion is formalized as multi-objective optimization — evaluating relevance, structural validation, and novelty simultaneously, and identifying non-dominated claims via Pareto-optimal selection. Experiments on heterogeneous population datasets "produce more interpretable phenotypes, reveal context-dependent causal structures and generate high-quality claims that align with both data and scientific evidence." Against rule-based and LLM-only baselines it achieves "the best trade-off across plausibility, novelty, validation and relevance," and in retrieval-augmented settings **Recall@5 = 0.98** with a hallucination rate of **0.05**.

⚠️ *"Best trade-off" is a claim about the composite NPS, not a per-axis sweep. On plausibility, validation, and relevance the rule-based baseline is substantially better.*

## Progression
- **peer** [The Compressive Knowledge Graph Hypothesis: Which Graph Facts Matter for Scientific Hypothesis Generation?](260526_The_Compressive_Knowledge_Graph_Hypothesis_Which_Graph_Facts_Matter.md) · 260526 · 「HypoAgent: An Agentic Framework for Interactive Abductive Hypothesis Generation over Knowledge Graphs」 · 260529

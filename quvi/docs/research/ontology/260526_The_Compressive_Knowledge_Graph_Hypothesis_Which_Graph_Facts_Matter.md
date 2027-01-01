# The Compressive Knowledge Graph Hypothesis: Which Graph Facts Matter for Scientific Hypothesis Generation?

**Source** arXiv preprint · 2026-05-26 · [original](https://arxiv.org/abs/2605.27176) · Shashwat Sourav, Viktoriia Baibakova, Sanjay Das, Ran Elgedawy, Maria Mahbub, Emily Herron, Tirthankar Ghosal
**Difficulty** L2 · **Verdict** CORE
- **Data**: the 100-problem evaluation set is public — `huggingface.co/datasets/matter2mech/battery-science-problems`

## Abstract
Knowledge graphs (KGs) can provide language models with structured scientific context, but it is unclear *which* graph facts actually shape the generated hypotheses. This paper validates KG-guided hypothesis generation using three language models in the battery materials domain. It systematically modifies the local KG along several dimensions — density, ontology richness, topology, control structure, etc. — and measures the effect of each change on the output. The key finding is that **useful KG signal is often recoverable not from the full local graph but from a compact, scientifically structured subgraph**. That said, compression methods vary, and redundancy exists across selection approaches.

## Progression
- **peer** [A phenotype-driven and evidence-governed framework for knowledge graph enrichment and hypotheses discovery in population data](260418_Phenotype_Driven_Evidence_Governed_KG_Enrichment_Hypotheses_Discovery.md) · 260418 · 「HypoAgent: An Agentic Framework for Interactive Abductive Hypothesis Generation over Knowledge Graphs」 · 260529
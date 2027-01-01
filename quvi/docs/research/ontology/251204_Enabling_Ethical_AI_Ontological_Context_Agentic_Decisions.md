# Enabling Ethical AI: A case study in using Ontological Context for Justified Agentic AI Decisions

**Source** arXiv · 2025-12-04 · [original](https://arxiv.org/abs/2512.04822) · Liam McGee, James Harvey, Lucy Cull, Andreas Vermeulen, Bart-Floris Visscher, Malvika Sharan
**Difficulty** L2 · **Verdict** CORE
> 🔴 **Why this document needed a rewrite.** Its `Key Results` section contained **no numbers at all** — a "Baseline → Improved" table — and its Limitations listed five plausible items. The paper runs a **controlled experiment** (3 LLMs × 5 cycles × 8 tests, 0–5 rating scales, Sign tests with p-values and 95% CIs) and concedes exactly **two** limitations, both sharper than any of the five invented ones. Separately, `SaaS`, `on-premise` and `intelligent feed` occur **0 times** in the paper, so the previous description of Avantra AIR was fabricated.

## Abstract
This paper presents a collaborative human-AI approach to building an inspectable semantic layer for Agentic AI. AI agents first propose candidate knowledge structures from diverse data sources; domain experts then **validate, correct, and extend** them, with their feedback used to improve subsequent models. Through this process, tacit institutional knowledge is captured, response quality and efficiency are improved, and **institutional amnesia** is mitigated. The authors argue for a shift from post-hoc explanation to **justifiable** Agentic AI, where decisions are grounded in explicit, inspectable evidence and reasoning accessible to both experts and non-specialists.

The stated problem has two halves. First, LLMs are built with a *generalised* semantic context and "lack explicit, institution-specific grounding", while enterprise data "rarely comes with an inspectable semantic layer" — constructing one requires labour-intensive "**data archaeology**": cleaning, modelling, and curating knowledge into ontologies and taxonomies. Second, explainability methods such as saliency maps expose an "**interpretability gap**": "they highlight *what* the model attends to but not *why*, leaving decision processes opaque."

## Progression
- **next** [G-SPEC: Graph-Symbolic Policy Enforcement for Safe Agentic AI](251223_G_SPEC_Graph_Symbolic_Policy_Enforcement_Safe_Agentic_AI.md) · 251223 — ON(paper)-1: G-SPEC adds deterministic NKG+SHACL pre-execution enforcement to OntoKai's inspectable Toulmin justification (diff-table row inserted)
- **peer** [Provenance-Enhanced Statements in Knowledge Graphs](260613_Paper_Provenance_Enhanced_Statements_In_Knowledge_Graphs.md) · 260613

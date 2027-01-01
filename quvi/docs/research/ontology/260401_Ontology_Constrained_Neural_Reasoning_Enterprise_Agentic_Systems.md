# Ontology-Constrained Neural Reasoning in Enterprise Agentic Systems: A Neurosymbolic Architecture for Domain-Grounded AI Agents

**Source** arXiv preprint · 2026-04-01 · [original](https://arxiv.org/abs/2604.00555) · Thanh Luong Tuan (Golden Gate University, San Francisco; Foundation AgenticOS)
**Difficulty** L3 · **Verdict** CORE

## Abstract

Proposes a neurosymbolic architecture inside the Foundation AgenticOS (FAOS) platform. It grounds LLM agents through **three ontology layers — Role (ℛ), Domain (𝒟), and Interaction (ℐ)** — and formalizes **"asymmetric neurosymbolic coupling"**.

⚠️ *Correction (2026-07-28)*: an earlier version of this doc described the layers as "Foundation → Domain → Task" and described asymmetric coupling as a designed mechanism in which the ontology hard-constrains the input and *soft-suggests* on the output. Both are wrong. The layers are **Role / Domain / Interaction**, and "asymmetric coupling" is the author's name for a **gap he diagnoses in his own deployed system**: the ontology constrains inputs (context assembly, tool discovery, governance thresholds) but does **not validate outputs at all**. Output-side coupling (§4.3, §7) is *proposed architecture, not implemented and not evaluated* (§9.5). In the author's words: "the ontology **guides but does not enforce**."

Evaluation: a controlled within-subject experiment, **600 runs (50 tasks × 4 conditions × 3 repetitions)** across five regulated industries — **FinTech, Insurance, Healthcare, Vietnamese Banking, and Vietnamese Insurance** (⚠️ the earlier version listed "finance, healthcare, manufacturing, retail, legal" — invented). Ontology-coupled agents beat ungrounded ones on Metric Accuracy (p<.001, Kendall's W=.460), Regulatory Compliance (p=.003, W=.318), and Role Consistency (p<.001, W=.614). The implemented layers (L1–L3) run in production across 21 industry verticals with 650+ agents.

## Progression
- **next** [The Semantic Training Gap: Ontology-Grounded Tool Architectures for Industrial AI Agent Systems](260512_Paper_Semantic_Training_Gap_Ontology_Grounded_Tool_Architectures_Industrial_AI.md) · 260512
- **next** [Ontology-Amplified Distillation and Contextuality Auditing for Sovereign Enterprise Language Models: A Combined Proof-of-Mechanism and Negative-Results Method Study](../model_training/260711_Paper_Ontology_Amplified_Distillation_And_Contextuality_Auditing_For_Sovereign_Enterprise_Language_Models.md) · 260711 — same author; ontology as inference-time constraint -> bakes grounding into weights
- **next** [Narrow and Deep: An Ontology Tower as the Knowledge of an LLM Agent for an Industrial Equipment System](261008_Paper_Narrow_And_Deep_An_Ontology_Tower_As_The_Knowledge_Of_An_LLM_Agent_For_An_Industrial_Equipment_System.md) · 261008 — FAOS grounds enterprise agents through role, domain and interaction ontology layers across 650+ agents; the tower is the single-plant opposite, one system narrow and deep, with a preregistered four-model evaluation and live runs
- **peer** [Organizational Memory for Agentic Business Process Execution](260703_Paper_Organizational_Memory_For_Agentic_Business_Process_Execution.md) · 260703
- **see also** [One Index for Subsumption and Roll-up across Time, Geography, and Ontology](260623_Paper_One_Index_For_Subsumption_And_Roll_Up_Across_Time_Geography_And_Ontology.md) · 260623

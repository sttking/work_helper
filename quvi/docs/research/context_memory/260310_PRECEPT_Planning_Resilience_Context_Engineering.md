# PRECEPT: Planning Resilience via Experience, Context Engineering & Probing Trajectories

**Source** arXiv · 2026-03-10 · [original](https://arxiv.org/abs/2603.09641) · Arash Shahmansoori
**Difficulty** L3 · **Verdict** CORE
- **Full title**: "PRECEPT: Planning Resilience via Experience, Context Engineering & Probing Trajectories — A Unified Framework for Test-Time Adaptation with Compositional Rule Learning and Pareto-Guided Prompt Evolution"

## Abstract

A unified framework that addresses **four** stated limitations of LLM agents that store knowledge in natural language: "(1) **Compositional explosion** — 2^N condition combinations require O(2^N) training; (2) **Interpretation degradation** — verbal retrieval accuracy degrades exponentially with N; (3) **Drift blindness** — stale rules persist indefinitely; (4) **Sample inefficiency** — RL needs β=100+, verbal methods β=5+, while deployment demands β≤3." PRECEPT integrates three components: (1) **deterministic rule retrieval** via structured condition keys (O(1) hash-based), (2) **conflict-aware memory** (Evo-Memory) leveraging Bayesian reliability assessment and rule invalidation, and (3) a Pareto-optimization-based **prompt evolution mechanism** (COMPASS). By eliminating interpretation errors through exact matching and enabling compositional stacking via a semantic hierarchy, it achieves a +41.1pp first-try advantage, +33.3pp compositional generalization, and 61% fewer steps relative to Full Reflexion.

## Progression
- **next** [Loosely-Structured Software: Engineering Context, Structure, and Evolution Entropy in Runtime-Rewired Multi-Agent Systems](260316_Loosely_Structured_Software_Context_Engineering_Runtime_Rewired_Multi_Agent.md) · 260316

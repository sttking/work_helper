# Declarative Data Services (DDS): Structured Agentic Discovery for Composing Data Systems

**Source** arXiv preprint · 2026-05-20 · [original](https://arxiv.org/abs/2605.20690) · Shanshan Ye, Duo Lu (equal contribution; affiliations not specified)
**Difficulty** L2 · **Verdict** CORE

## Abstract
When attempting agentic discovery over a multi-system data backend (e.g., a trading backend), an unbounded coding agent fails to converge because of the heterogeneous search space and an imbalance of compositional knowledge. This paper proposes Declarative Data Services (DDS) — a 4-layer typed contract (intent → operator DAG → per-system skills → runtime attribution) that decomposes the global search into bounded sub-searches, where sub-agents explore within each typed space, pass knowledge forward as forward citations, and route errors backward as typed signals. On a trading-backend workload, the unbounded agent reached only a 20% success rate on T2 (end-to-end smoke query), whereas DDS + a 5-iteration loop achieved 100% on T2. Runtime failures are converted into skill patches and reused as inline citations in the next deployment.

## Progression
- **prev** [Data-Copilot: Bridging Billions of Data and Humans with Autonomous Workflow](230612_Data_Copilot_Bridging_Billions_Data_Humans_Autonomous_Workflow.md) · 230612
- **prev** [DSPy: Compiling Declarative Language Model Calls](231005_DSPy_Compiling_Declarative_Language_Model_Calls.md) · 231005

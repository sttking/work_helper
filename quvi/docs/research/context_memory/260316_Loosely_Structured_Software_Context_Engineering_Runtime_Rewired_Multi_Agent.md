# Loosely-Structured Software: Engineering Context, Structure, and Evolution Entropy in Runtime-Rewired Multi-Agent Systems

**Source** arXiv preprint · 2026-03-16 · [original](https://arxiv.org/abs/2603.15690) · Weihao Zhang (**HKUST**), Yitong Zhou (**AI Chip Center for Emerging Smart Systems**, Hong Kong SAR), Huanyu Qu (**University of Macau**), Hongyi Li (**Tsinghua University**)
**Difficulty** L3 · **Verdict** CORE

## Abstract

Argues that scaling LLM-based multi-agent systems requires neither prompt tuning nor improved model intelligence alone, but fundamentally a new software paradigm.
**Whereas M³-ACE (260309) dynamically maintained a shared context with fixed tools, this paper goes a step further and proposes the Loosely-Structured Software paradigm, which generates, rewires, and self-rewrites the agent-artifact binding and the artifact lifecycle themselves at runtime — preserving adaptability under uncertainty via a 3-layer View/Structure/Evolution + semantic control block.**
It proposes a new paradigm called **Loosely-Structured Software (LSS)**, which emphasizes not the construction of deterministic logic but **runtime generation and evolution under uncertainty**. The LSS framework is composed of 3 layers, and ⚠️ **each layer tames a *different* entropy** — a structure the earlier summary collapsed into a single "evolution entropy":

| Layer | §title | Entropy it governs |
|---|---|---|
| **View/Context Engineering** | "Taming **Context** Entropy" | context pressure — managing the execution environment and maintaining task-relevant Views |
| **Structure Engineering** | "Taming **Self-Organization** Entropy" | dynamic binding over artifacts and agents |
| **Evolution Engineering** | "Taming **Evolutionary** Entropy" | the lifecycle of self-rewriting artifacts |

The problem statement is quantitative in spirit: "capability does not scale linearly with the number of agents. In practice, larger teams often amplify errors and coordination overhead." The paper explicitly draws its analogy from **object-oriented programming**, positioning LSS design patterns against OOP patterns that "map to static class hierarchies and compile-time relationships."

⚠️ **"Semantic control block" is not a structured artifact with named fields.** The paper's usage: "we develop LSS **design patterns as** semantic control blocks that stabilize fluid, inference-mediated interactions," and "LSS Design Patterns (e.g., **Semantic Router**, **Mediator**) *operate as* semantic control blocks." It is a characterization of what the patterns *do*, not a template. See the correction under Core Concepts.

## Progression
- **prev** [MemSkill: Learning and Evolving Memory Skills for Self-Evolving Agents](260202_MemSkill_Learning_And_Evolving_Memory_Skills.md) · 260202
- **prev** [PRECEPT: Planning Resilience via Experience, Context Engineering & Probing Trajectories](260310_PRECEPT_Planning_Resilience_Context_Engineering.md) · 260310

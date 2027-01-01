# From Business Events to Auditable Decisions: Ontology-Governed Graph Simulation for Enterprise AI

**Source** arXiv preprint · 2026-04-08 · [original](https://arxiv.org/abs/2604.08603) · Hongyin Zhu, Jinming Liang, Mengjun Hou, Ruifan Tang, Xianbin Zhu, Jingyuan Yang, Yuanman Mao, Feng Wu
**Difficulty** L2 · **Verdict** CORE

## Abstract
Existing LLM-based agent systems share a common architectural flaw: rather than simulating how a business event reconfigures the knowledge space, they generate answers directly in an unconstrained knowledge space. This produces decisions that are fluent but ungrounded and impossible to audit. This paper presents LOM-action. A business event triggers scenario conditions encoded in an enterprise ontology (EO), and a deterministic graph mutation is performed in an isolated sandbox, evolving a working copy of a subgraph into a scenario-valid simulation graph. Every decision is derived only from this evolved graph. The core pipeline is event -> simulation -> decision, implemented as a dual architecture of skill mode and reasoning mode. Every decision produces a fully traceable audit log. LOM-action achieved 93.82% accuracy and 98.74% tool-chain F1 against Doubao-1.8 and DeepSeek-V3.2, whereas the frontier baselines recorded only 24-36% F1 despite 80% accuracy, exposing an "illusive accuracy" phenomenon. The 4x F1 advantage confirms that ontology-based event-driven simulation, not model scale, is the architectural precondition for trustworthy enterprise decision intelligence.

## Progression
- **peer** [Organizational Memory for Agentic Business Process Execution](260703_Paper_Organizational_Memory_For_Agentic_Business_Process_Execution.md) · 260703

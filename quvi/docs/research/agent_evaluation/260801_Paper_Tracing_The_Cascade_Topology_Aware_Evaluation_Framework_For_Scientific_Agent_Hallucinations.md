# Tracing the Cascade: A Topology-Aware Evaluation Framework for Scientific Agent Hallucinations

**Source** arXiv preprint · 2026-08-01 · [original](https://arxiv.org/abs/2608.00711) · Xinshun Feng, Ziqi Miao, Lijun Li, Jing Shao (affiliations not listed on the arXiv abstract page)
**Difficulty** L3 · **Verdict** CORE

## Abstract

In scientific settings the underlying knowledge is **densely interconnected**, so a single erroneous claim on a foundational concept **propagates through multi-step reasoning and corrupts whole trajectories**. Existing hallucination benchmarks operate at the surface — facts treated in isolation, uniform accuracy metrics, topology ignored. **SCHEMA** is the first **evidence-grounded, topology-aware** evaluation framework for hallucinations in scientific agents. It automatically **constructs scientific concept graphs** from benchmark seeds and literature evidence, **synthesizes graph-grounded tasks** spanning claim verification, multi-hop reasoning, open-ended explanation and experimental code generation, and evaluates with two complementary diagnostics: a **trajectory hallucination pipeline** that audits intermediate reasoning at scale via a **topology-weighted severity score**, and a **multi-agent counterfactual attribution module** that pinpoints the causal mechanism behind selected failures. Two findings: hallucinations **concentrate at a small set of highly connected knowledge hubs**, and **final-answer accuracy decouples from trajectory honesty** — models often reach correct conclusions through structurally flawed reasoning. The conclusion is that **terminal accuracy alone is an insufficient reliability signal** for high-stakes use.

## Progression
- **prev** [GraphEval: A Knowledge-Graph Based LLM Hallucination Evaluation Framework](240715_Paper_GraphEval_Knowledge_Graph_Based_LLM_Hallucination_Evaluation_Framework.md) · 240715 — trajectory-level topology-weighted severity vs per-triple localization on a static output
- **prev** [Evaluating Agentic AI in the Wild: Failure Modes, Drift Patterns, and a Production Evaluation Framework](260502_Evaluating_Agentic_AI_In_The_Wild_Failure_Modes_PAEF.md) · 260502 — measures structurally the cascade PAEF only names in its taxonomy
- **peer** [Continuous Monitoring of Large-Scale Generative AI via Deterministic Knowledge Graph Structures](250904_Paper_Continuous_Monitoring_Of_Large_Scale_Generative_AI_Via_Deterministic_Knowledge_Graph_Structures.md) · 250904

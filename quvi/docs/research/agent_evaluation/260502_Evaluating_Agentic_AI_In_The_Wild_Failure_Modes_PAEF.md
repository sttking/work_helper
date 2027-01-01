# Evaluating Agentic AI in the Wild: Failure Modes, Drift Patterns, and a Production Evaluation Framework

**Source** arXiv preprint · 2026-05-02 · [original](https://arxiv.org/abs/2605.01604) · Mukund Pandey (**Independent Researcher**, single author)
**Difficulty** L3 · **Verdict** CORE

## Abstract

Existing LLM evaluation frameworks (HELM, MT-Bench, AgentBench, BIG-bench) assume controlled, single-session, lab-scale environments and fail to address the problems that arise when agentic AI operates continuously in production — compounding decision error, tool failure cascade, non-deterministic output drift, and the absence of ground truth for long-horizon tasks. This paper presents three contributions. (1) A taxonomy of **7 failure modes** grounded in observation of a production agentic system operating at billion-event scale. (2) An empirical demonstration of where ROUGE, BERTScore, accuracy/AUC, and the agentic benchmarks above miss each failure mode — showing that 4 of the 7 are **not** detected at all and 3 are detected only after the lag of multiple evaluation cycles. (3) **PAEF (Production Agentic Evaluation Framework)** — a 5-dimension framework for continuous evaluation over production traffic rather than episodic benchmarks, including an open-source reference implementation.

## Progression
- **prev** [Systematic debugging for AI agents: Introducing the AgentRx framework](260312_blog_agentrx_systematic_debugging_ai_agents_microsoft.md) · 260312
- **next** [Agent observability needs feedback to power learning](260505_blog_agent_observability_needs_feedback_langchain.md) · 260505
- **next** [Tracing the Cascade: A Topology-Aware Evaluation Framework for Scientific Agent Hallucinations](260801_Paper_Tracing_The_Cascade_Topology_Aware_Evaluation_Framework_For_Scientific_Agent_Hallucinations.md) · 260801 — measures structurally the cascade PAEF only names in its taxonomy
- **peer** [Monitoring Agentic Systems Before They're Reliable](260601_Monitoring_Agentic_Systems_Before_Theyre_Reliable.md) · 260601 · [Catching One in Five: LLM-as-Judge Blind Spots in Production Multi-Turn Transaction Agents](260609_Paper_Catching_One_In_Five_LLM_As_Judge_Blind_Spots_Production_Multi_Turn_Transaction_Agents.md) · 260609 · [Agents Need Feature Flags](../agent_engineering/260718_Blog_Agents_Need_Feature_Flags.md) · 260718 · [Learned Execution Graphs for Anomaly Detection & Drift in APIs — Ritvik Pandya, JP Morgan Chase](260722_Blog_Learned_Execution_Graphs_For_Anomaly_Detection_And_Drift_In_APIs_Ritvik_Pandya_JPMorgan.md) · 260722

# SLEA-RL: Step-Level Experience Augmented Reinforcement Learning for Multi-Turn Agentic Training

**Source** arXiv · 2026-03-18 · [original](https://arxiv.org/abs/2603.18079) · Prince Zizhuang Wang, Shuli Jiang
**Difficulty** L3 · **Verdict** CORE

## Abstract

Addresses the limitation that LLM agents cannot reuse experience across episodes. Existing methods retrieve experience only once at the start of an episode, so alignment drifts as the multi-turn task progresses. SLEA-RL proposes a framework that retrieves relevant experience at each step based on the current observation. It integrates three core elements: observation clustering for efficient retrieval, a self-evolving library that captures success strategies and failure patterns, and step-level credit assignment for fine-grained advantage estimation.

## Progression
- **prev** [Agent Lightning: RL Without Code Rewrites](251211_Agent_Lightning_RL_Without_Code_Rewrites.md) · 251211
- **prev** [Information Fidelity in Tool-Using LLM Agents: A Martingale Analysis of MCP](../agent_engineering/260210_Information_Fidelity_Tool_Using_LLM_Agents.md) · 260210

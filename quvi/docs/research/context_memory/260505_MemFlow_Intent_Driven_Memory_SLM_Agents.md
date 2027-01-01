# MemFlow: Intent-Driven Memory Orchestration for Small Language Model Agents

**Source** arXiv preprint · 2026-05-05 · [original](https://arxiv.org/abs/2605.03312) · Jiayi Chen, Yingcong Li, Guiling Wang
**Difficulty** L2 · **Verdict** CORE

## Abstract
When deploying a Small Language Model (SLM) as an agent, the core cause of memory failure in extended conversations is that it ignores the fact that different query types categorically require different retrieval strategies. MemFlow proposes a framework that classifies queries by intent type and routes them to a specialized memory tier. Four specialized agents collaborate — Router (query classification), Memory Agent (manages 3-tier retrieval), Answer Agent (response generation), and Validator (retries with a heavier tier on failure). The 3-tier memory consists of Profile Lookup (simple fact lookup), Targeted Retrieval (retrieving a specific episode), and Deep Reasoning (compound reasoning). On Qwen3-1.7B it achieves roughly a 2× accuracy improvement over the full-context SLM baseline across 3 benchmarks, demonstrating that structured routing + deterministic evidence preparation enhances long-horizon agent effectiveness in resource-constrained environments.

## Progression
- **peer** [Intent-Driven Situation Tracking for User-Centric Multi-Turn Agents](260816_Paper_Intent_Driven_Situation_Tracking_For_User_Centric_Multi_Turn_Agents.md) · 260816

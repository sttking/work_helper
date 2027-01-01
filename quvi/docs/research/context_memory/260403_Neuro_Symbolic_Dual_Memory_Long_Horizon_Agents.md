# Aligning Progress and Feasibility: A Neuro-Symbolic Dual Memory Framework for Long-Horizon LLM Agents

**Source** arXiv · 2026-04-03 · [original](https://arxiv.org/abs/2604.02734) · Bin Wen, Yang Chen, Lan-Zhe Guo (**Nanjing University**); Ruoxuan Zhang, Hongxia Xie (**Jilin University**)
**Difficulty** L2 · **Verdict** CORE

## Abstract

Identifies two fundamental errors LLM agents frequently fall into in long-horizon decision-making: **global Progress Drift** (deviation from the goal) and **local Feasibility Violation** (attempting infeasible actions). Existing methods try to solve both problems at once within a single paradigm, but the two are intrinsically different — the former needs fuzzy semantic planning, the latter strict logical constraint. The **Neuro-Symbolic Dual Memory Framework** explicitly separates semantic progress guidance from logical feasibility verification. At inference it invokes the two memories synchronously: (1) the neural-network-based **Progress Memory** extracts a semantic blueprint from successful trajectories to guide global task advancement, and (2) the symbolic-logic-based **Feasibility Memory** performs strict logical validation with an executable Python verification function synthesized from failed transitions. It significantly outperforms competitive baselines on ALFWorld, WebShop, and TextCraft, and greatly reduces the invalid action rate and average trajectory length.

## Progression
- **prev** [Voyager: An Open-Ended Embodied Agent with LLMs](../agent_engineering/230525_Voyager_Open_Ended_Embodied_Agent.md) · 230525
- **next** [Remember the Decision, Not the Description: A Rate-Distortion Framework for Agent Memory](260511_DeMem_Rate_Distortion_Framework_Agent_Memory.md) · 260511
- **next** [Rashomon Memory: Towards Argumentation-Driven Retrieval for Multi-Perspective Agent Memory](260404_Rashomon_Memory_Argumentation_Driven_Retrieval_Multi_Perspective_Agent_Memory.md) · 260404 — differentiation-table linkify: memory split by goal/perspective vs by function (progress/feasibility dual memory)
- **see also** [Do Agents Know What They Can't Do? Evaluating Feasibility Awareness in Tool-Using Agents](../agent_evaluation/260527_Do_Agents_Know_What_They_Cant_Do_Feasibility_Awareness_Tool_Using_Agents.md) · 260527

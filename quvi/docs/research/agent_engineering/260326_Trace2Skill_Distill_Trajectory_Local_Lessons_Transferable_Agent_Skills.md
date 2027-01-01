# Trace2Skill: Distill Trajectory-Local Lessons into Transferable Agent Skills

**Source** arXiv · 2026-03-26 · [original](https://arxiv.org/abs/2603.25158) · Jingwei Ni, Yihao Liu, Xinpeng Liu, Yutao Sun, Mengyu Zhou, Pengyu Cheng, Dexin Wang, Xiaoxi Jiang, Guanjun Jiang
**Difficulty** L3 · **Verdict** CORE

## Abstract

Equipping LLM agents with domain-specific skills is central to solving complex tasks, but manual authoring creates a scalability bottleneck.
**A continuation of the AA(paper)-5 progression of agent skill acquisition — here the approach distills transferable skills from execution trajectories through a parallel sub-agent fleet.**
Conversely, automatic skill generation relies on shallow parametric knowledge or sequentially overfits to trajectory-local lessons that do not generalize, yielding brittle or fragmentary results. To overcome this, the paper proposes Trace2Skill — a framework that imitates how human experts author skills, analyzing broad execution experience holistically and then distilling it into a single comprehensive guide. Instead of reacting sequentially to individual trajectories, it dispatches a parallel sub-agent fleet to analyze a diverse execution pool, extracts per-trajectory lessons, and then hierarchically consolidates them through inductive reasoning into a unified, conflict-free skill directory. It supports both deepening existing human-authored skills and creating new skills from scratch. Across challenging domains such as spreadsheets, VisionQA, and mathematical reasoning, it significantly outperforms strong baselines including Anthropic's official xlsx skill. Critically, trajectory-based evolution does not merely memorize task instances or model-specific quirks; the evolved skills transfer across LLM scales and generalize in OOD settings. For example, a skill evolved by Qwen3.5-35B on its own trajectories improved a Qwen3.5-122B agent's WikiTableQuestions performance by up to 57.65 absolute percentage points.

## Progression
- **prev** [Voyager: An Open-Ended Embodied Agent with LLMs](230525_Voyager_Open_Ended_Embodied_Agent.md) · 230525
- **peer** [Multi-Agent Transactive Memory](../context_memory/260618_Paper_Multi_Agent_Transactive_Memory.md) · 260618
- **see also** [ConMem: Structured Memory-Guided Adaptation in Training-Free Multi-Agent Systems](../context_memory/260607_Paper_ConMem_Structured_Memory_Guided_Adaptation_Training_Free_Multi_Agent_Systems.md) · 260607

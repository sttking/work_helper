# Voyager: An Open-Ended Embodied Agent with Large Language Models

**Source** arXiv · 2023-05-25 · [original](https://arxiv.org/abs/2305.16291) · Guanzhi Wang, Yuqi Xie, Yunfan Jiang, Ajay Mandlekar, Chaowei Xiao, Yuke Zhu, Linxi Fan, Anima Anandkumar (NVIDIA, Caltech, UT Austin, Stanford, ASU, UW Madison)
**Difficulty** L4 · **Verdict** CORE

## Abstract

**[ReAct(221006)](221006_ReAct_Reasoning_And_Acting.md) established the reason-act loop within a single episode, and [Toolformer(230209)](230209_Toolformer_Language_Models_Teach_Themselves_To_Use_Tools.md) demonstrated self-supervised learning of tool use, but a lifelong learning mechanism that continually accumulates and reuses skills across episodes was absent.**

Voyager is the first LLM-powered open-ended embodied agent (embodied lifelong learning agent), which continually explores the world, acquires diverse skills, and makes new discoveries in Minecraft without human intervention. It proposes three core components: (1) an **automatic curriculum** that maximizes exploration, (2) an **ever-growing skill library** that stores and retrieves complex behaviors, and (3) an **iterative prompting mechanism** driven by environment feedback and self-verification. It interacts with GPT-4 in a black-box manner and operates without fine-tuning model parameters. It attains 3.3x more items obtained, 2.3x longer travel distance, and 15.3x faster tech-tree progression than prior SOTA.

## Progression
- **prev** [ReAct: Synergizing Reasoning and Acting in Language Models](221006_ReAct_Reasoning_And_Acting.md) · 221006
- **prev** [Toolformer: Language Models Can Teach Themselves to Use Tools](230209_Toolformer_Language_Models_Teach_Themselves_To_Use_Tools.md) · 230209
- **next** [ConMem: Structured Memory-Guided Adaptation in Training-Free Multi-Agent Systems](../context_memory/260607_Paper_ConMem_Structured_Memory_Guided_Adaptation_Training_Free_Multi_Agent_Systems.md) · 260607
- **next** [Agent Learning via Early Experience (ALEE)](../model_training/251001_agent_learning_early_experience.md) · 251001
- **next** [Trace2Skill: Distill Trajectory-Local Lessons into Transferable Agent Skills](260326_Trace2Skill_Distill_Trajectory_Local_Lessons_Transferable_Agent_Skills.md) · 260326
- **next** [EvoAgent: An Evolvable Agent Framework with Skill Learning and Multi-Agent Delegation](260422_EvoAgent_Evolvable_Agent_Skill_Learning_Multi_Agent_Delegation.md) · 260422
- **next** [Aligning Progress and Feasibility: A Neuro-Symbolic Dual Memory Framework for Long-Horizon LLM Agents](../context_memory/260403_Neuro_Symbolic_Dual_Memory_Long_Horizon_Agents.md) · 260403
- **next** [T-Eval: Evaluating the Tool Utilization Capability of Large Language Models Step by Step](../agent_evaluation/231221_T_Eval_Evaluating_Tool_Utilization_Capability_Step_By_Step.md) · 231221 — T-Eval differentiates its diagnostic decomposition against Voyager's skill-library autonomous exploration

# EvoAgent: An Evolvable Agent Framework with Skill Learning and Multi-Agent Delegation

**Source** arXiv 2604.20133 · 2026-04-22 · [original](https://arxiv.org/abs/2604.20133) · Aimin Zhang, Jiajing Guo, Fuwei Jia, Chen Lv, Fangzheng Li — **Focus AI Center, Focus Technology Co., Ltd.**; Boyu Wang — Engineering Research Center of Digital Forensics, Nanjing University of Information Science and Technology; Fangzheng Li also Nanjing University of Science and Technology. **Industry paper**: EvoAgent is deployed in Focus Technology's own real-world foreign-trade assistant product
**Difficulty** L2 · **Verdict** CORE

## Abstract

**EvoAgent** is an evolvable LLM agent framework that integrates structured skill learning with hierarchical sub-agent delegation. It models a skill as a multi-file structured capability unit equipped with a triggering mechanism and evolutionary metadata, and supports continuous skill creation·optimization through a user-feedback-driven closed loop. With a 3-stage skill matching strategy and a 3-layer memory architecture, it supports dynamic task decomposition of complex problems and long-term capability accumulation. In real foreign-trade scenario experiments, after integrating EvoAgent, GPT-5.2 showed significant gains in professionalism·accuracy·practical utility, with the overall average score improving by **about 28%** in a 5-dimensional LLM-as-Judge evaluation. Model-transfer experiments suggest that an agent system's performance depends not only on backbone capability but also on **model-architecture synergy**.

⚠️ **What "model-architecture synergy" actually means here is that EvoAgent makes the other two models *worse*.** GPT4.1 loses ~13% after integration; Qwen3.5-35B-A3B falls to ~85% of its standalone score. The finding is not "architecture adds value on top of any model" but "this architecture helps only the backbone it was tuned against, and degrades others."

## Progression
- **prev** [Voyager: An Open-Ended Embodied Agent with LLMs](230525_Voyager_Open_Ended_Embodied_Agent.md) · 230525

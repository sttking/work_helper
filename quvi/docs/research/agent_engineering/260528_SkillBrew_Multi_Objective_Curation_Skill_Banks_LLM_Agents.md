# SkillBrew: Multi-Objective Curation of Skill Banks for LLM Agents

**Source** arXiv preprint · 2026-05-28 · [original](https://arxiv.org/abs/2605.29440) · Wentao Hu, Zhendong Chu, Yiming Zhang, Junda Wu, Ming Jin, Xiangyu Zhao, Yilei Shao, Yanfeng Wang, Qingsong Wen (affiliations not listed on the arXiv page)
**Difficulty** L3 · **Verdict** CORE

## Abstract

Retrieval-augmented LLM agents increasingly rely on a curated repository (skill bank) of reusable textual principles (skills) to guide decision-making on complex tasks. But existing methods expand these banks in an **append-only** fashion, "continuously adding new skills without removing redundant, outdated, or harmful ones, resulting in inefficient and poorly curated repositories." The authors propose **SkillBrew**, which formulates skill-bank curation as a **constrained multi-objective problem** — a desirable bank must be *useful* to the agent, *diverse* in its content, and provide good *coverage* of the query distribution — formalized as **Pareto-aware optimization under a utility constraint** and solved via a **bi-level propose-then-verify loop**. Evaluated on two public benchmarks (ALFWorld, WebShop), the findings suggest that treating skill banks as objects of principled curation rather than ever-growing append-only logs is an important step toward self-improving LLM agents.

## Progression
- **next** [SkillOpt: Agent Skills as Trainable Parameters](260630_Blog_SkillOpt_Agent_Skills_As_Trainable_Parameters.md) · 260630 — skill-bank curation as lifecycle artifacts
- **next** [EvoDS: Self-Evolving Autonomous Data Science Agent with Skill Learning and Context Management](260602_EvoDS_Self_Evolving_Autonomous_Data_Science_Agent_Skill_Learning_Context_Management.md) · 260602
- **see also** 「Swarm Skills: A Portable, Self-Evolving Multi-Agent System Specification for Coordination Engineering」 · 260511 · [From Raw Interaction to Reusable Knowledge: Rethinking Memory for AI Agents](../context_memory/260310_blog_microsoft_research_plugmem_rethinking_memory.md) · 260310

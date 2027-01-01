# LifeMem: Enabling Lifelong Experience Reuse for LLM Agents

**Source** EMNLP 2026 Main Conference · 2026-09-11 · [original](https://arxiv.org/abs/2609.12655) · Yuli Qiu, Yutong Li, Wei Su, Heyan Huang, Yuang Guo (Beijing Institute of Technology), Zeming Liu (Beihang University), Wanxiang Che (Harbin Institute of Technology), Haifeng Wang
**Difficulty** L2 · **Verdict** CORE

## Abstract

LLM agents are expected to adapt continuously over a lifetime by reusing past experience, but existing memory-based agents fail on two counts: they do not transfer reusable experience across environments, and they forget catastrophically as experience accumulates. LifeMem is a lifelong learning framework addressing both. During learning it clusters accumulated interaction trajectories by their underlying workflow and extracts reusable skills from each cluster; at inference time, facing a new task, the agent recalls the relevant skills and trajectories to guide its actions. The evaluation spans 10 environments and over 13,000 tasks, with 2,000 newly annotated interaction trajectories. LifeMem both reduces forgetting on already-learned tasks and improves cross-task transfer relative to prior memory-based agents. Further analysis reports two findings about the regime rather than the method: the order in which tasks stream in affects what is learned, and consolidating structurally similar trajectories inside memory — rather than storing them separately — improves performance.

## Progression
- **prev** [From Memory to Skills: Evidence-Grounded Co-Evolution Governance for Long-Horizon LLM Agents](260718_Paper_From_Memory_To_Skills_Evidence_Grounded_Co_Evolution_Governance_Long_Horizon_LLM_Agents.md) · 260718 — trajectory-to-skill distillation moved to the lifelong regime, evaluated on forgetting and cross-environment transfer
- **prev** [Metis: Bridging Text and Code Memory for Self-Evolving Agents](260623_Paper_Metis_Bridging_Text_And_Code_Memory_For_Self_Evolving_Agents.md) · 260623 — stored-experience representation for self-evolving agents; adds workflow clustering and consolidation of similar trajectories
- **prev** [Towards Persistent Case-Based Memory for Autonomous Data Science: A CBR-Augmented R&D-Agent with a Locally Deployable Small Language Model](260604_Towards_Persistent_Case_Based_Memory_For_Autonomous_Data_Science.md) · 260604 — training-free persistent experience reuse extended across environments and task streams
- **see also** [Are Self-Evolving Agents Continual Learners?](261019_Paper_Are_Self_Evolving_Agents_Continual_Learners.md) · 261019

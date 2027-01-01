# Library Drift: Diagnosing and Fixing a Silent Failure Mode in Self-Evolving LLM Skill Libraries

**Source** arXiv preprint · 2026-05-20 · [original](https://arxiv.org/abs/2605.19576) · Xing Zhang, Yanwei Cui, Guanghui Wang, Ziyuan Li, Wei Qiu, Bing Zhu, Peiyang He
**Difficulty** L3 · **Verdict** CORE

## Abstract

This paper identifies a silent failure mode called **library drift** that arises in self-evolving LLM skill libraries — a phenomenon where skills accumulate without lifecycle governance, degrading retrieval and causing performance to stagnate. The motivating observation is a **SkillsBench** result the authors cite (not their own experiment): *"LLM-authored skills deliver +0.0pp gain while human-curated ones deliver +16.2pp."* They provide three contributions — (1) reproducible triggers that expose the problem through ablations, (2) trace-level diagnostics via an evidence log carrying per-skill metrics, and (3) a governance solution combining **outcome-driven retirement + bounded active capacity + meta-skill authoring**. In their own setup this moves a baseline of 0.258 to a late-window mean of **0.584 pass@1** over 100 rounds on MBPP+ hard-100.

## Progression
- **prev** [SOLAR: A Self-Optimizing Open-Ended Autonomous Agent for Lifelong Learning and Continual Adaptation](../model_training/260323_Paper_SOLAR_Self_Optimizing_Open_Ended_Autonomous_Agent_Lifelong_Learning_Continual_Adaptation.md) · 260323
- **prev** [Zep: A Temporal Knowledge Graph Architecture for Agent Memory](../context_memory/250120_Paper_Zep_Temporal_Knowledge_Graph_Architecture_Agent_Memory.md) · 250120
- **next** [SkillComposer: Learning to Evolve Agent Skills for Specification and Generalization](260605_SkillComposer_Learning_To_Evolve_Agent_Skills_For_Specification_And_Generalization.md) · 260605
- **next** [SkillSight: Seeing Through Shared Descriptions for Accurate Skill Retrieval](260721_Paper_SkillSight_Seeing_Through_Shared_Descriptions_For_Accurate_Skill_Retrieval.md) · 260721
- **rival** [When Not to Imitate: Boundary-Aware Skill Memory for Reliable Tool-Use LLM Agents](260823_Paper_When_Not_To_Imitate_Boundary_Aware_Skill_Memory_For_Reliable_Tool_Use_LLM_Agents.md) · 260823 — bank-level retirement vs. per-instance applicability and abstention
- **peer** [Ratchet: A Minimal Hygiene Recipe for Self-Evolving LLM Agents](260522_Paper_Ratchet_Minimal_Hygiene_Recipe_Self_Evolving_LLM_Agents.md) · 260522 · [Formal Skill: Programmable Runtime Skills for Efficient and Accurate LLM Agents](260520_Paper_Formal_Skill_Programmable_Runtime_Skills_Efficient_Accurate_LLM_Agents.md) · 260520 · [Tool-Making and Self-Evolving LLM Agents in Low-Latency Systems](260709_Paper_Tool_Making_And_Self_Evolving_LLM_Agents_In_Low_Latency_Systems.md) · 260709 · 260826

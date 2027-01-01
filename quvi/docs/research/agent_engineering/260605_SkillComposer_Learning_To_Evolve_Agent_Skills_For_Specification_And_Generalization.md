# SkillComposer: Learning to Evolve Agent Skills for Specification and Generalization

**Source** arXiv preprint · 2026-06-05 · [original](https://arxiv.org/abs/2606.06079) · Qi Zhang, Zhaopeng Feng, Xiaonan Shi, Xiaomeng Hu, Chu Liu, Pengjun Xie, Xiaobin Wang, Jieping Ye, Bryan Hooi, Haobo Wang, Junbo Zhao (affiliations not listed on the arXiv page)
**Difficulty** L3 · **Verdict** CORE

## Abstract
There is a fundamental trade-off in agent skill development — raising task-specific precision (precision tailored to a particular task) lowers transferability (transfer to other tasks), and pursuing generalization loosens specification compliance.
**Where the line had RL-trained skill extraction, evolution, and bank management as a single management policy, SkillComposer decomposes skill composition into three learnable operations — create, improve, merge — and lets a small 4B composer, decoupled from a large executor, self-evolve them at inference time.** It supports three deployment modes — offline, online, hybrid — and on τ²-Bench, LiveCodeBench v6, and AppWorld, SkillComposer-4B lifts a 27B executor by **+4.5 on τ²-Bench (83.5 → 88.0)** and **+3.4 on LiveCodeBench v6 (79.7 → 83.1)**, both in online mode, generalizing to previously unseen domains and task categories. Skills evolve **at inference time without ground-truth supervision**; training uses **delta-pass-rate-guided** rejection sampling.

Two framing corrections worth carrying:

- **The gains are not confined to the small-composer-lifts-large-executor story.** The largest τ²-Bench improvement in the paper is on the **4B executor** (+6.2, 79.5 → 85.7 hybrid), and the single largest cell anywhere is **+13.7 on the Airline domain** at 4B. Cross-model transfer is a *robustness* result — "skill quality is largely decoupled from the composer's capacity" — not the source of the headline numbers.
- **Merge and improve are not simply complementary; in the offline setting they interfere.** §5.1 shows Create/Merge (77.5 / 59.0) beating Create/Merge/Improve (76.9 / 57.9), and adding Improve to Create *hurts* LiveCodeBench by −1.2. The paper's conclusion is that "indiscriminate specification during offline construction partially counteracts the generalization benefit of Skill Merge" — improve belongs in online/hybrid, where there is a specific target task to specialize toward.

## Progression
- **prev** [Equipping agents for the real world with Agent Skills](260301_blog_equipping_agents_agent_skills_anthropic.md) · 260301
- **prev** [Library Drift: Diagnosing and Fixing a Silent Failure Mode in Self-Evolving LLM Skill Libraries](260520_Paper_Library_Drift_Diagnosing_Fixing_Silent_Failure_Mode_Self_Evolving_LLM_Skill_Libraries.md) · 260520
- **peer** [SkillBrew: Multi-Objective Curation of Skill Banks for LLM Agents](260528_SkillBrew_Multi_Objective_Curation_Skill_Banks_LLM_Agents.md) · 260528

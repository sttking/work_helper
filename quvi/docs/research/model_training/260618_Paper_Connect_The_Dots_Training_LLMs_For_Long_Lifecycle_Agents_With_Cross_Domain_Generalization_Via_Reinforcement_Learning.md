# Connect the Dots: Training LLMs for Long-Lifecycle Agents with Cross-Domain Generalization Via Reinforcement Learning

**Source** arXiv preprint · 2026-06-18 · [original](https://arxiv.org/abs/2606.20002) · Yanxi Chen*, Weijie Shi*, Yuexiang Xie, Boyi Hu, Yaliang Li, Bolin Ding, Jingren Zhou — **Alibaba Group** (Weijie Shi at HKUST and Boyi Hu at HKU, both interning at Alibaba; *equal contribution). The Alibaba guess was right.
**Difficulty** L2 · **Verdict** KEEP
- **Code**: released in **Trinity-RFT** — `github.com/agentscope-ai/Trinity-RFT/tree/research/cod/examples/research_cod`

## Abstract

A **long-lifecycle agent** deployed over a long period must enter an environment and solve a task sequence while continually exploring and learning from experience, accumulating the understanding so gained into context to perform better on later tasks. This paper names this ability **Connect the Dots (CoD)** and defines synthesizing fragmentary experiences into a generalizable understanding by connecting them as the **meta-capability** of a long-lifecycle agent. To directly train CoD via end-to-end RL, it proposes a GRPO-style RL algorithm with fine-grained credit assignment. Experiments demonstrate the utility of end-to-end RL training in the CoD setting, and show OOD generalization along **three** axes — **within the training domains** (harder instances, longer sequences), **across different domains**, and **from CoD to Ralph-loop settings**.

**The framework has two named halves** the record collapsed into one: **CoD-Deploy** is the abstraction of long-lifecycle deployment — a rollout that *interleaves* `solve-task` and `update-context` episodes — and **CoD-Train** is the RL post-training whose **rollout pattern exactly matches CoD-Deploy**. That match is the paper's central design claim: standard task-by-task RL is labelled "**Misaligned**" with the deployment pattern in Figure 1, CoD-Train "**Aligned**".

The paper describes itself as **proof-of-concept** throughout, and is explicit that CoD is **complementary to, not a replacement for, standard task-by-task RL** — "akin to the relation between fluid and crystallized intelligence".

## Progression
In progression MT(paper)-5 (agent training: trajectory SFT → tool RL → autonomous FT → skill internalization), the lifelong-internalization cluster — [SIRI (260601)](260601_SIRI_Self_Internalizing_RL_With_Intrinsic_Skills.md) → [LifeSkill (260603)](260603_LifeSkill_Skill_Enhanced_Test_Time_Co_Evolution_Online_Lifelong_Learning.md) → [MemoPilot (260607)](260607_Paper_From_Player_To_Master_Test_Time_Learning_LLM_Agents_RL_Over_Memory.md) — this paper joins it but, whereas those all stayed at online skill internalization within a single benchmark, adds the previously-absent **cross-domain generalization axis (Chain-of-Domains)**. At the same time, it sits as a bridge to progression MT(paper)-19 (agentic RL at scale — the training unit moving to environments·workflows).

- **prev** [Learning While Acting: A Skill-Enhanced Test-Time Co-Evolution Framework for Online Lifelong Learning Agents](260603_LifeSkill_Skill_Enhanced_Test_Time_Co_Evolution_Online_Lifelong_Learning.md) · 260603 — cross-domain axis over online lifelong
- **prev** [From Player to Master: Enhancing Test-Time Learning of LLM Agents via Reinforcement Learning over Memory](260607_Paper_From_Player_To_Master_Test_Time_Learning_LLM_Agents_RL_Over_Memory.md) · 260607 — weight-internalize vs textual-memory
- **prev** [SIRI: Self-Internalizing Reinforcement Learning with Intrinsic Skills for LLM Agent Training](260601_SIRI_Self_Internalizing_RL_With_Intrinsic_Skills.md) · 260601 — intrinsic skill internalization, single-domain
- **peer** [Synthesize and Reward — Reinforcement Learning for Multi-Step Tool Use in Live Environments](260602_Synthesize_And_Reward_RL_For_Multi_Step_Tool_Use_In_Live_Environments.md) · 260602

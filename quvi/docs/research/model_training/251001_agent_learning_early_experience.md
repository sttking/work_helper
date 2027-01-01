# Agent Learning via Early Experience (ALEE)

**Source** arXiv · 2025-10-01 · [original](https://arxiv.org/abs/2510.08558)
**Difficulty** L3 · **Verdict** CORE

## Abstract

The long-term goal of language agents is to **learn and improve through their own experience**, yet most current agents rely on **supervised fine-tuning (SFT) over expert-demonstration data**, which carries fundamental limits to scaling and generalization.
**[Voyager (230525)](../agent_engineering/230525_Voyager_Open_Ended_Embodied_Agent.md) proposed lifelong learning based on a skill library, but it was restricted to code-based skills and lacked systematic use of failure trajectories.**
This paper proposes a middle-ground paradigm called **"Early Experience."** Using trajectory data (both successes and failures) that the agent generates directly from its initial interactions with the environment, the resulting future states serve as the supervision signal — without an explicit reward signal. It studies two strategies — **Implicit World Modeling** and **Self-Reflection** — evaluated **separately, not combined**, across 8 environments and three models, with consistent gains over imitation learning (typically **+3 to +8 points**, ranging +0.6 to +18.4) and improved out-of-domain (OOD) generalization.

⚠️ The earlier version of this summary reported "+15–25%p over ReAct and +8–15%p over Expert SFT", a benchmark list including Mind2Web and OSWorld, and Llama-2 models up to 70B. **None of that is in the paper**.

## Progression
- **prev** [Voyager: An Open-Ended Embodied Agent with LLMs](../agent_engineering/230525_Voyager_Open_Ended_Embodied_Agent.md) · 230525
- **next** [EvoScientist: Towards Multi-Agent Evolving AI Scientists for End-to-End Scientific Discovery](../context_memory/260309_EvoScientist_Multi_Agent_Evolving_AI_Scientists.md) · 260309 — EvoScientist linkifies Agent Learning Early Experience as differentiation predecessor (early experience -> explicit EMA distillation)

# It Takes Two: Your GRPO Is Secretly DPO

**Source** arXiv preprint · 2025-10-01 · [original](https://arxiv.org/abs/2510.00977) · Yihong Wu, Liheng Ma, Lei Ding, Muzhi Li, Xinyu Wang, Kejia Chen, Zhan Su, Zhanguang Zhang, Chenyang Huang, Yingxue Zhang, Mark Coates, Jian-Yun Nie (McGill University, Huawei Noah's Ark Lab)
**Difficulty** L3 · **Verdict** CORE

## Abstract

**「DPO(230529)」 achieved reward-free alignment and 「GRPO(240205)」 achieved critic-free RL, but the mathematical relationship between the two approaches remained unclear.** **GRPO (Group Relative Policy Optimization)** has emerged as a representative reinforcement learning algorithm for LLM post-training. Unlike PPO, it estimates the advantage function from group-level statistics without a critic model, reducing the variance of the policy gradient. GRPO's effectiveness is conventionally attributed to **accurate advantage estimation enabled by a large group size**, but this paper offers a different perspective. GRPO's actual effectiveness stems from an **implicit contrastive objective** in the optimization process, which reduces variance via a control variate technique. This perspective establishes a fundamental connection between GRPO and **DPO** — group size affects only the Monte Carlo estimate of the contrastive objective. To verify this, the authors investigate a **minimal 2-rollout setting (2-GRPO)**. 2-GRPO matches 16-GRPO's performance (typically within 1–2 points, and *better* on most benchmarks at 7B) while consuming only **12.5% of the rollouts** and cutting **training time by over 70%**.

## Progression
- **prev** [A Minimalist Approach to LLM Reasoning: from Rejection Sampling to Reinforce](250415_Minimalist_LLM_Reasoning_Rejection_Sampling_To_Reinforce.md) · 250415 — Mutual differentiation-table naming: RAFT drops rollouts for SFT, 2-GRPO minimizes rollouts inside RL (complementary cost-reduction routes)
- **next** [Skills-Coach: A Self-Evolving Skill Optimizer via Training-Free GRPO](260430_Skills_Coach_Self_Evolving_Skill_Optimizer_Training_Free_GRPO.md) · 260430
- **peer** [Reinforcement Learning for LLM-based Event Forecasting](260614_Paper_Reinforcement_Learning_For_LLM_Based_Event_Forecasting.md) · 260614

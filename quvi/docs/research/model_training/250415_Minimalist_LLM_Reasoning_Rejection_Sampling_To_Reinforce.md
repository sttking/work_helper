# A Minimalist Approach to LLM Reasoning: from Rejection Sampling to Reinforce

**Source** arXiv preprint · 2025-04-15 · [original](https://arxiv.org/abs/2504.11343) · Wei Xiong, Jiarui Yao, Yuhui Xu, Bo Pang, Lei Wang, Doyen Sahoo, Junnan Li, Nan Jiang, Tong Zhang, Caiming Xiong, Hanze Dong (Salesforce AI Research, UIUC)
**Difficulty** L3 · **Verdict** CORE

## Abstract

**「GRPO(240205)」 and 「DAPO(250318)」 have improved the efficiency and stability of RL algorithms, yet the complexity of the RL infrastructure itself remained a barrier to entry.** This paper examines reinforcement learning approaches for LLM reasoning tasks. The key finding is that **RAFT, a simple rejection-sampling baseline that trains only on positively rewarded samples**, shows **competitive performance** with GRPO and PPO (RAFT++ 52.5 vs GRPO 53.9 average on Qwen2.5-Math-7B). It further proposes **Reinforce-Rej**, which filters out prompts whose responses are entirely wrong or entirely correct, claiming better **KL efficiency** than PPO and GRPO. The analysis shows RAFT's ceiling comes from **policy-entropy collapse** — negative samples turn out to be what sustains exploration — so the conclusion is not that negatives are dispensable but that progress needs a **more principled design** for incorporating them rather than using them indiscriminately. Headline framing: **sample selection matters more than algorithmic complexity.**

## Progression
- **prev** [STaR: Bootstrapping Reasoning With Reasoning](220328_STaR_Bootstrapping_Reasoning_With_Reasoning.md) · 220328 — Reinforce-Rej shares STaR's rejection philosophy and adds difficulty filtering (named in diff table)
- **next** [Skills-Coach: A Self-Evolving Skill Optimizer via Training-Free GRPO](260430_Skills_Coach_Self_Evolving_Skill_Optimizer_Training_Free_GRPO.md) · 260430
- **next** [It Takes Two: Your GRPO Is Secretly DPO](251001_It_Takes_Two_GRPO_Is_Secretly_DPO.md) · 251001 — Mutual differentiation-table naming: RAFT drops rollouts for SFT, 2-GRPO minimizes rollouts inside RL (complementary cost-reduction routes)
- **peer** [Selective Left-Shift: Turning Test-Time Compute and Difficulty-based Curation into Training Data for Low-Resource Code Generation](260708_Paper_Selective_Left_Shift_Test_Time_Compute_And_Difficulty_Curation_Into_Training_Data.md) · 260708

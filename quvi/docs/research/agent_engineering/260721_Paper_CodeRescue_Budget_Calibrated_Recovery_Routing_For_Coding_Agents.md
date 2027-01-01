# CodeRescue: Budget-Calibrated Recovery Routing for Coding Agents

**Source** arXiv preprint · 2026-07-21 · [original](https://arxiv.org/abs/2607.19338) · Qijia He, Jiayi Cheng, Chenqian Le, Rui Wang, Xunmei Liu, Yixian Chen, Jie Mei, Zhihao Wang, Xupeng Chen, Yuhuan Chen, Tao Wang
**Difficulty** L3 · **Verdict** CORE

## Abstract
Coding agents run in executable environments where **a failed attempt produces actionable feedback, not just a wrong answer** — and that changes the economics of recovery. Existing cost-aware systems treat failure as a **cascade** decision: try a cheap model, escalate hard cases to an expensive one. CodeRescue rejects the cascade premise: in coding, execution feedback can make *further cheap-model recovery* worthwhile, so the real question is post-failure and budgeted — **spend more cheap compute, or escalate?** The paper formulates this as **recovery routing over heterogeneous actions**, trains a supervised router from execution rollouts, and adds a **Conformal Risk Control (CRC)** layer that picks a deployment-time cost penalty *without retraining* and gives marginal expected-cost control under exchangeability. Across held-out failures from five coding benchmarks, cheap recovery and escalation show **complementary** success patterns; in the main GPT-5.4-nano / GPT-5.4 setting, one CRC-calibrated frontier point **exceeds always-escalate solve rate while using 35% of its mean recovery cost**.

## Progression
- **prev** [Don't Blindly Trust It: How Unreliable Feedback Breaks Tool-Using LLM Agents](260619_Paper_Dont_Blindly_Trust_It_How_Unreliable_Feedback_Breaks_Tool_Using_LLM_Agents.md) · 260619

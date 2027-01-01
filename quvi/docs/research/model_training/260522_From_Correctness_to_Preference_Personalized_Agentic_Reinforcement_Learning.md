# From Correctness to Preference: A Framework for Personalized Agentic Reinforcement Learning

**Source** arXiv preprint · 2026-05-22 · [original](https://arxiv.org/abs/2605.23382) · Ranxu Zhang, Zeyang Li, Jiacheng Huang, Rui Zhang, Xiaozhou Xu, Sun Zhe, Yanyong Zhang, Chao Wang
**Difficulty** L3 · **Verdict** CORE

## Abstract

Agentic RL has produced strong results on tasks with a clear success signal, but a substantial share of real agent applications require **user-conditioned behavior** — even for the same query, different users need different planning strategies and tool-use decisions. This setting raises three difficulties: (1) generic reward fails to capture heterogeneous user preferences, (2) observed behavior is entangled with the conformity effect, and (3) flat memory does not support personalized skill retrieval. The authors propose a unified personalized Agentic RL framework that embeds personalization into training-time optimization. The core is **PARPO (Personalized Anchor Reward-Decoupled Policy Optimization)**, which decouples the generic task-quality reward from the personalized preference reward and stabilizes training under heterogeneous reward scales with a user-specific anchor. In addition, they introduce a **two-stage preference-disentangled reward model** and **PSGM (Preference-Aligned Skill Evolution Graph Memory)** to perform personalized supervision and preference-aligned skill retrieval. It consistently outperforms strong memory·RL baselines on ETAPP, ETAPP-Hard, and SJAgent.

## Progression

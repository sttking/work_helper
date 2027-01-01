# DualSQL: Text-to-SQL with Multi-Agent Reinforcement Learning

**Source** arXiv preprint · 2026-09-16 · [original](https://arxiv.org/abs/2609.18135) · Shijie Chen (The Ohio State University; work done during an internship at Google), Yu Gan, Yeounoh Chung, Jiani Zhang, Quannan Li, Sravan Babu Bodapati, Cody J. Greer, Fatma Ozcan (Google), Yu Su (The Ohio State University)
**Difficulty** L3 · **Verdict** CORE

## Abstract

State-of-the-art Text-to-SQL systems are multi-agent pipelines built around two tasks — schema linking and SQL generation — and existing work trains a separate model for each, leaving the synergy between them unused. DualSQL runs both agents off a single model backbone: they share the same weights and the same agentic scaffold, which lets the pair be optimized jointly under one multi-agent reinforcement learning framework. Three database access tools ground the agents' multi-step reasoning in actual interaction with the database rather than in schema text alone. Multi-agent RL at this scale is unstable, so the paper adds rollout guardrail mechanisms that prevent model collapse and keep the system improving through training, and replaces the usual execution-match reward with robust execution match (REX), a correctness metric intended to judge SQL more accurately and so give a cleaner reward signal. Trained on only 3,755 examples, DualSQL-4B reaches 68.0% execution accuracy on the BIRD development set — matching prior 7B models — and DualSQL-8B reaches 71.1%, ahead of previous single-model state of the art at 32B parameters. Evidence is BIRD-only.

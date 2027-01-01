# Retrospective Harness Optimization: Improving LLM Agents via Self-Preference over Trajectory Rollouts

**Source** arXiv preprint · 2026-06-04 · [original](https://arxiv.org/abs/2606.05922) · Wenbo Pan, Shujie Liu, Chin-Yew Lin, Jingying Zeng, Xianfeng Tang, Xiangyang Zhou, Yan Lu, Xiaohua Jia
**Difficulty** L3 · **Verdict** CORE

## Abstract

RHO (Retrospective Harness Optimization) optimizes only the **harness (prompt·tool·scaffold)** in a self-supervised way from past trajectories, without touching the agent's weights. The core idea is to, without an external grader, select diverse and difficult tasks from past execution logs and re-execute them in parallel, analyze the rollouts via **self-validation and self-consistency**, then compare the improvement proposals via **pairwise self-preference** and adopt the best. In a single optimization cycle it raised the SWE-Bench Pro pass rate from 59%→78%, effectively targeting past failure modes across the software-engineering, technical-work, and knowledge-work domains. The central claim is that it maintains long-horizon accuracy despite having no external grading whatsoever.

⚠️ **The +19 on SWE-Bench Pro is an outlier, not the pattern.** The other two benchmarks move far less: Terminal-Bench 2 **0.71 → 0.76 (+5)** and GAIA-2 **0.29 → 0.37 (+8)**. A summary carrying only the 59→78 figure implies uniform transformation; the paper's own table shows one dramatic result and two modest ones.

**Setup**: the base harness is the **Codex agent running GPT-5.5 at high reasoning effort**. The harness is materialized as a **configurable workspace folder** — markdown files for instructions and skills, plus **executable scripts as tools**. Coreset size *k* = 10; 3 parallel trajectory samples and 3 harness proposals. Benchmarks are split into a trajectory set (used to generate the past-trajectory pool with the vanilla agent) and a held-out test set. Code at `github.com/wbopan/retro-harness`.

## Progression
- **rival** [ReasoningBank: Enabling agents to learn from experience](../context_memory/260421_blog_google_reasoningbank_agents_learn_from_experience.md) · 260421 — Fixing the harness vs distilling memory
- **see also** [Continually improving our agent harness](260430_blog_cursor_continually_improving_agent_harness.md) · 260430

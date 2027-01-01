# Measuring Harness-Induced Belief Divergence in Multi-Step LLM Agents

**Source** arXiv preprint · 2026-07-05 · [original](https://arxiv.org/abs/2607.04528) · Haiwen Yi, Xinyuan Song (affiliations not listed on the arXiv page)
**Difficulty** L3 · **Verdict** CORE

## Abstract

Agent benchmarks report whether a task was solved, but the agent reaches that outcome through a **harness** that controls what it sees, which actions it can take, which failures are repaired, which states are verified, and which evidence is logged. This paper shows that **the harness changes the agent's multi-step beliefs even when the task, environment, and base LLM are fixed**. It introduces a **belief-rollout diagnostic** — structured K-step trajectories over nine belief dimensions (progress, risk, recoverability, constraints, failure mode, uncertainty, future success, repair cost, next action) elicited under alternative harnesses — and defines a **cross-harness belief divergence** decomposed into an **arrival** term (immediate interface shifts) and a **growth** term (horizon-dependent belief drift). On controlled coding tasks and SWE-bench Verified / Terminal-Bench stress tests, blocked actions, compressed repairs, selective verification, and cost-aware evidence pruning **often preserve terminal success while changing the beliefs that drive later decisions**. A no-training protocol (**BIWM**) canonicalizes observations, logs censored branches, unrolls repair traces, records verification masks, shadow-executes risky branches, and aligns belief trajectories across harness views. Conclusion: **harness design is an experimental variable in agent evaluation, not an implementation detail**.

## Progression
- **next** [Rethinking the Evaluation of Harness Evolution for Agents](260714_Paper_Rethinking_The_Evaluation_Of_Harness_Evolution_For_Agents.md) · 260714 — the search loop itself invalidates the estimate, where the prior fixes the harness per condition
- **theoretical_motivation** [Evaluating AI Agents Live at the Grounded Reasoning Cup](260818_Blog_Evaluating_AI_Agents_Live_At_The_Grounded_Reasoning_Cup.md) · 260818

# Execution-Verified Reinforcement Learning for Optimization Modeling

**Source** arXiv · 2026-04-01 · [original](https://arxiv.org/abs/2604.00442) · Runda Guan, Xiangqing Shen, Jiajun Zhang, Yifan Zhang, Jian Cheng, Rui Xia
**Difficulty** L2 · **Verdict** CORE

## Abstract

This work proposes **EVOM** (Execution-Verified Optimization Modeling), which treats a mathematical programming solver as a **deterministic, interactive verifier**. Given a natural-language problem **and a target solver** — the solver is part of the prompt, so the policy is *solver-conditioned* — EVOM generates solver-specific code, executes it in a sandboxed harness, and converts execution outcomes into scalar rewards, optimized with **GRPO and DAPO** in a closed-loop generate–execute–feedback–update process. The outcome-only formulation removes process-level supervision and **enables cross-solver generalization by switching the verification environment rather than reconstructing solver-specific datasets**. Experiments on **NL4OPT, MAMO, IndustryOR and OptiBench** across **Gurobi, OR-Tools and COPT** show it matches or outperforms process-supervised SFT, supports zero-shot solver transfer, and achieves low-cost adaptation by continuing training under the target backend.

## Progression

# RoboPhD: Self-Improving Text-to-SQL Through Autonomous Agent Evolution

**Source** arXiv · 2026-01-03 · [original](https://arxiv.org/abs/2601.01126) · Andrew Borthwick, Stephen Ash (Independent Researchers) · **code open-sourced**: https://github.com/andborth/RoboPhD
**Difficulty** L3 · **Verdict** CORE
> ✅ **All 27 numeric claims check out** — Tables 1 and 2 are exact, K=32, 18 iterations, 22 min/evolution, ~$2/evolution, 73.67%, and "16th overall on the BIRD leaderboard **as of December 2025**". Two *non-numeric* misreadings and several substantive gaps, below.

## Abstract

It proposes RoboPhD, a system in which an AI agent **autonomously conducts research** to improve Text-to-SQL performance. The core is a closed-loop evolution cycle of a SQL Generation Agent and an Evolution Agent, implementing survival-of-the-fittest dynamics with an **ELO-based selection mechanism**. Starting from a 70-line naive baseline, it evolves into a 1,500-line agent over 18 iterations, **autonomously discovering** strategies such as size-adaptive database analysis **without external domain knowledge**. It achieves 73.67% on the BIRD test set (16th on the leaderboard).

## Progression
- **prev** [Reasoning-SQL: RL with SQL Tailored Partial Rewards](250329_Reasoning_SQL_RL_With_Partial_Rewards.md) · 250329
- **prev** [Alpha-SQL: Zero-Shot Text-to-SQL using Monte Carlo Tree Search](250224_Alpha_SQL_Zero_Shot_Text_to_SQL_Using_MCTS.md) · 250224
- **next** [AgentSM: Semantic Memory for Agentic Text-to-SQL](260122_AgentSM_Semantic_Memory_for_Agentic_Text_to_SQL.md) · 260122

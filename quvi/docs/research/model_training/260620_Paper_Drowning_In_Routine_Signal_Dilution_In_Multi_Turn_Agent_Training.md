# Drowning in Routine: Signal Dilution in Multi-Turn Agent Training

**Source** arXiv preprint · 2026-06-20 · [original](https://arxiv.org/abs/2606.22164) · Yann Pernot, Vi Retault (no affiliations are given on the paper)
**Difficulty** L3 · **Verdict** CORE

## Abstract
A multi-turn agent alternates between consequential decisions and routine execution — some actions change the downstream return distribution, while others are necessary but reward-equivalent. The cost of trajectory-level credit assignment, often blamed on long horizons, is in fact governed by **decision density ρ** (the fraction of turns whose actions affect the return). When decision density is low, routine turns cause **signal dilution**: in a trajectory-level estimator like GRPO they add no expected signal while adding gradient variance. Under explicit assumptions, the resulting turn-level→trajectory-level signal-to-noise ratio scales as **ρ^(−1/2)** as long as critic error is controlled. The same analysis identifies a complementary regime: when decision density is high, trajectory-level methods can stay competitive while avoiding the critic cost. In a controlled environment where ρ can be tuned precisely, the predicted scaling is reproduced at **R²=0.999**, and the training-step gap widens sharply as ρ→0.

## Progression
- **prev** [SQL-ASTRA: Alleviating Sparse Feedback in Agentic SQL via Column-Set Matching and Trajectory Aggregation](../nl2sql/260317_SQL_ASTRA_Alleviating_Sparse_Feedback_Agentic_SQL.md) · 260317
- **next** [Self-Evolution for Multi-Turn Tool-Calling Agents via Divergence-Point Preference Learning](260622_Paper_Self_Evolution_For_Multi_Turn_Tool_Calling_Agents_Via_Divergence_Point_Preference_Learning.md) · 260622 — Self-Evolution concentrates signal on decisive divergence step (Drowning theorizes the dilution)

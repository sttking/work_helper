# The Stochastic Gap: A Markovian Framework for Pre-Deployment Reliability and Oversight-Cost Auditing in Agentic AI

**Source** arXiv preprint · 2026-03-25 · [original](https://arxiv.org/abs/2603.24582) · Biplab Pal (**CARDS, University of Maryland Baltimore County**), Santanu Bhattacharya (**MIT**)
**Difficulty** L3 · **Verdict** CORE
- **Data/code**: the log is the **public BPI Challenge 2019 dataset** (4TU.ResearchData); scripts rebuilding all figures ship with the manuscript.

## Abstract

A measure-theoretic Markov framework for auditing the pre-deployment reliability and oversight cost of agentic AI. Four core quantities: **state blind-spot mass `Bₙ(τ)`**, **state-action blind mass `B^SA_{π,n}(τ)`**, an **entropy-based human-in-the-loop escalation gate**, and an **expected oversight-cost identity** over the workflow visitation measure.

⚠️ **Three scope facts the earlier summary omitted, each of which changes how the numbers should be read:**

1. **The data is a public process-mining benchmark, not a private enterprise deployment** — the **Business Process Intelligence Challenge 2019 purchase-to-pay log**: 251,734 cases, **1,595,923 events, 42 distinct workflow actions**.
2. **There is no agent.** The study builds a **log-driven *simulated* agent** from a chronological 80/20 split of the same log. The paper is explicit that this is "**imitation-style**": correctness is scored against the next action realized in the historical trace, and the log is "**observational rather than agent-generated**," which "prevents direct counterfactual evaluation."
3. **The headline 0.0165 → 0.1253 is not a context-on/context-off comparison.** Read the sentence exactly: state refinement "expands the state space from 42 to 668 **and** raises state-action blind mass **from 0.0165 at τ = 50 to 0.1253 at τ = 1000**." *Both* the abstraction and the support threshold τ move. The like-for-like comparison from Table 2 is **0.0324 → 0.1253 at τ = 1000 (3.9×)** or **0.0077 → 0.0462 at τ = 200 (6×)** — not the 7.6× the earlier summary computed by dividing across two different τ.

The predictive claim: `m(s) = maxₐ π̂(a|s)` tracks realized autonomous step accuracy with a **mean absolute gap of 3.4 percentage points (max 4.0pp)** across `h₀ ∈ [1.0, 3.0]` — a mean, not a bound.

## Progression
- **peer** [Monitoring Agentic Systems Before They're Reliable](260601_Monitoring_Agentic_Systems_Before_Theyre_Reliable.md) · 260601 · [Agents Need Feature Flags](../agent_engineering/260718_Blog_Agents_Need_Feature_Flags.md) · 260718

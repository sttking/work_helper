# Rhythms of Work: Multi-Scale Interpretation of Human Behavioral Traces for Workplace Agents

**Source** arXiv preprint · 2026-09-03 · [original](https://arxiv.org/abs/2609.04556) · Lin Ai, Scott Counts
**Difficulty** L2 · **Verdict** CORE

## Abstract

Runtime traces have become a central substrate for understanding agentic systems, but the interpretation work so far asks what the *agent* did. A workplace agent faces the complementary problem: reading the human activity around it. Hours of low-level events hold rich evidence about a user's state yet are too granular to reason over, and the two usual remedies, flattening them into one stream or compressing them into a single embedding, both assume "summarize the user's behavior" has one correct answer. The paper argues interpretation is **resolution-dependent**: one trace should admit several addressable interpretations at different temporal grains. It builds a **multi-resolution vocabulary** of semantically normalized operators, recurring motifs, coherent episodes and day-level rhythms, each keeping the structure salient at its own horizon. Applied to **667 million human-attributed events** from a commercial productivity suite (50,000 users, 100 organizations) it yields 120 operator types, thousands of motifs, 25 episode types and five day-rhythm archetypes. Validation is on real telemetry: re-running the pipeline on a disjoint 2,000-user sample recovers the same taxonomy (structural stability), and on held-out users the full representation forecasts the next episode with a **17% relative macro-F1 gain** over a flat-operator baseline (predictive validity). A resolution ablation then shows no single level wins across agent-facing questions, so the recommendation is multi-resolution, query-conditioned access: the agent reads the grain a question needs, not one universal summary.

## Progression

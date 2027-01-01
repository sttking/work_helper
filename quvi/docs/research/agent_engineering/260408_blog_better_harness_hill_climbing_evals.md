# Better Harness: A Recipe for Harness Hill-Climbing with Evals

**Source** LangChain · 2026-04-08 · [original](https://blog.langchain.com/better-harness-a-recipe-for-harness-hill-climbing-with-evals/) · Vivek Trivedy (LangChain)
**Difficulty** L2 · **Verdict** CORE

## Summary
- An eval is the agent's training data, so harness improvement should borrow ML's discipline: tag evals by behavior category, then split them into optimization and holdout sets.
- The claimed contribution is scope, not algorithm — harness improvement is a compound system spanning data sourcing, experiment design, optimization and review & acceptance, not just the update step.
- Hill-climbing on Claude Sonnet 4.6 and GLM-5 surfaced four instruction patterns, three shared across both models — reported qualitatively, with no before/after scores.

## Progression
As an extension of the LangChain harness series established by [Harness Engineering (250801)](250801_Harness_Engineering.md), this post shifts focus to the optimization methodology of **how to iteratively improve a harness**. Applying ML's train/test split and generalization-verification principles to harness engineering, it provides a concrete recipe for eval-based hill-climbing. From an agent-evaluation standpoint, [Evaluating Agents: Pattern-Specific Scorers](../agent_evaluation/250122_Evaluating_Agents_Pattern_Specific_Scorers.md) covered per-pattern scorer design and "Ensure AI Agents Work: Evaluation Frameworks for Scaling Success" covered a multi-layer eval framework, whereas this post integrates them into an end-to-end workflow that collects·splits·optimizes·verifies evals.

- **prev** [Harness Engineering](250801_Harness_Engineering.md) · 250801
- **prev** [Evaluating Agents: Pattern-Specific Scorers](../agent_evaluation/250122_Evaluating_Agents_Pattern_Specific_Scorers.md) · 250122
- **next** [AutoSaddler: Automatic Harness Optimization with Durable Updates from Agent Execution Traces](260824_Paper_AutoSaddler_Automatic_Harness_Optimization_With_Durable_Updates_From_Agent_Execution_Traces.md) · 260824 — human hill-climbing of the scaffold; AutoSaddler automates diagnosis, patch and accept
- **peer** [Evals Are Broken, Use Them Anyway](../agent_evaluation/260606_Blog_Evals_Are_Broken_Use_Them_Anyway_Cline.md) · 260606 · [We Need An Ecosystem in AI, And Every Company Can Win A Place In It](../foundations/260604_Blog_We_Need_An_Ecosystem_In_AI_Satya_Nadella.md) · 260604

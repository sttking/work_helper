# Evaluating agents

**Source** Braintrust · 2025-01-22 · [original](https://www.braintrust.dev/blog/evaluating-agents) · Ornella Altunyan (Braintrust)
**Difficulty** L3 · **Verdict** CORE

## Summary
- Agent evaluation has to be designed per architecture pattern: each of the seven agentic patterns fails differently, so each earns its own scorer set rather than one generic suite.
- It separates the metric (the measurement) from the scorer (the code or LLM-as-judge function computing it), and picks scorer type by whether the check is exact/structural or subjective.
- Evaluate the final output first and drill into intermediate steps only when it fails, because agents that iteratively refine their own output hide the root cause of an early error.

## Progression
[「Building Effective Agents」](../agent_engineering/241219_Building_Effective_Agents.md) was a design textbook in which Anthropic, from the builder's side, distinguished workflow vs. agent and defined core patterns such as prompt chaining, routing, and orchestrator-workers. This article is the evaluation companion to that guide: taking the same pattern taxonomy (here, the 7 agentic patterns) as-is, it advances to **how to design a scorer tailored to each pattern's distinctive failure mode**. That is, if the predecessor answered "with what structure should you build an agent," this article answers "how do you measure and verify that structure per pattern," adding the metric vs. scorer distinction, criteria for choosing code-based vs. LLM-as-Judge, and a progressive-depth evaluation strategy.

- **prev** [Building Effective Agents](../agent_engineering/241219_Building_Effective_Agents.md) · 241219
- **next** [What 1,200 Production Deployments Reveal About LLMOps in 2025](../agent_engineering/251219_What_1200_Production_Deployments_Reveal_About_LLMOps.md) · 251219
- **next** [Better Harness: A Recipe for Harness Hill-Climbing with Evals](../agent_engineering/260408_blog_better_harness_hill_climbing_evals.md) · 260408
- **next** [Demystifying evals for AI agents](260109_Demystifying_Evals_For_AI_Agents.md) · 260109
- **next** [Agent Observability Powers Agent Evaluation](260222_Agent_Observability_Powers_Evaluation.md) · 260222
- **next** [From Traces to Insights: Understanding Agent Behavior at Scale](260120_blog_from_traces_to_insights_langchain.md) · 260120
- **next** [Evaluating alignment of behavioral dispositions in LLMs](260403_blog_google_evaluating_alignment_behavioral_dispositions.md) · 260403
- **next** [ConvApparel: Measuring and bridging the realism gap in user simulators](260409_Blog_ConvApparel_User_Simulator_Realism_Gap.md) · 260409
- **next** [Better Experiments with LLM Evals — A funnel, not a fork](260518_blog_spotify_llm_evals_funnel_not_fork.md) · 260518
- **see also** [Do Agents Know What They Can't Do? Evaluating Feasibility Awareness in Tool-Using Agents](260527_Do_Agents_Know_What_They_Cant_Do_Feasibility_Awareness_Tool_Using_Agents.md) · 260527

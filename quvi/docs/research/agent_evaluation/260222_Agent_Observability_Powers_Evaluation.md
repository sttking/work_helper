# Agent Observability Powers Agent Evaluation

**Source** LangChain · 2026-02-22 · [original](https://blog.langchain.com/agent-observability-powers-agent-evaluation/) · **Harrison Chase** (LangChain) — filed under "Conceptual Guide", 16 min read (the browser title has since been changed to "How to Debug & Evaluate AI Agents with Observability — LangChain Guide"; the in-page H1 is still "Agent observability powers agent evaluation")
**Difficulty** L2 · **Verdict** CORE

## Summary

- Agent observability and evaluation converge on the same foundation — traces — because agents are non-deterministic, so "the source of truth moves from code to traces".
- It defines three observability primitives — Run (a single LLM call), Trace (a full execution), Thread (a multi-turn conversation) — with an evaluation strategy per level.
- The same traces used for debugging also feed evaluation datasets, online monitoring, and AI-driven pattern analysis.

## Progression
This post is the starting point of the PE-1 progression. It argues that agent observability and evaluation converge on the same foundation of traces, and defines the three observability primitives Run·Trace·Thread. Later, [You Don't Know What Your Agent Will Do Until It's in Production](260226_Agent_Observability_In_Production.md) extends the same framework from a production-monitoring perspective.

- **prev** [What 1,200 Production Deployments Reveal About LLMOps in 2025](../agent_engineering/251219_What_1200_Production_Deployments_Reveal_About_LLMOps.md) · 251219
- **prev** [Self-Improving Agents: the Agent Harness for Reliable Code](../agent_engineering/260217_Closing_The_Loop_Agents_Telemetry.md) · 260217
- **prev** [Evaluating Agents: Pattern-Specific Scorers](250122_Evaluating_Agents_Pattern_Specific_Scorers.md) · 250122
- **prev** [From Traces to Insights: Understanding Agent Behavior at Scale](260120_blog_from_traces_to_insights_langchain.md) · 260120
- **prev** [Demystifying evals for AI agents](260109_Demystifying_Evals_For_AI_Agents.md) · 260109
- **prev** [LLM Evals: Everything You Need to Know](260115_LLM_Evals_Everything_You_Need_To_Know.md) · 260115
- **next** [You Don't Know What Your Agent Will Do Until It's in Production](260226_Agent_Observability_In_Production.md) · 260226
- **next** [Learned Execution Graphs for Anomaly Detection & Drift in APIs — Ritvik Pandya, JP Morgan Chase](260722_Blog_Learned_Execution_Graphs_For_Anomaly_Detection_And_Drift_In_APIs_Ritvik_Pandya_JPMorgan.md) · 260722
- **peer** ["It's Hard to Eval" Is a Product Smell](260629_Blog_Its_Hard_To_Eval_Is_A_Product_Smell.md) · 260629
- **see also** [Agent observability needs feedback to power learning](260505_blog_agent_observability_needs_feedback_langchain.md) · 260505

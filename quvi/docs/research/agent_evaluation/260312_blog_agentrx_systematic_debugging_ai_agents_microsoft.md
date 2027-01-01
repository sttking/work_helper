# Systematic debugging for AI agents: Introducing the AgentRx framework

**Source** Microsoft Research · 2026-03-12 · [original](https://www.microsoft.com/en-us/research/blog/systematic-debugging-for-ai-agents-introducing-the-agentrx-framework/) · Shraddha Barke, Arnav Goyal, Alind Khare, Chetan Bansal (Microsoft Research)
**Difficulty** L3 · **Verdict** CORE
- **Underlying paper**: *AgentRx: Diagnosing AI Agent Failures from Execution Trajectories* (linked from the post; the blog itself is the announcement)

## Summary
- Microsoft Research's AgentRx is a domain-agnostic framework that automatically finds the root cause of an agent failure from its execution trajectory.
- It runs a four-stage pipeline — trajectory normalization, constraint synthesis, guarded evaluation, LLM judging — to pick out the critical failure step.
- Released with 115 hand-annotated failure trajectories and a 9-category taxonomy, it beats prompting baselines by +23.6% on localization and +22.9% on root-cause attribution.

## Progression
Rather than a runtime mechanism that detects and corrects agent errors mid-execution, this post focuses on post-hoc debugging of failed trajectories and proposes a framework that automatically identifies the critical failure step. Where 「XAI for Coding Agent Failures」 attempted to convert a coding agent's execution traces into interpretable insights, AgentRx secures generality through domain-agnostic constraint synthesis and guarded evaluation.

- **prev** [General Agent Evaluation](260226_General_Agent_Evaluation.md) · 260226
- **next** [TriEx: A Game-based Tri-View Framework for Explaining Internal Reasoning in Multi-Agent LLMs](260421_TriEx_Tri_View_Framework_Explaining_Multi_Agent_LLMs.md) · 260421
- **next** [Evaluating Agentic AI in the Wild: Failure Modes, Drift Patterns, and a Production Evaluation Framework](260502_Evaluating_Agentic_AI_In_The_Wild_Failure_Modes_PAEF.md) · 260502
- **next** [Epistemic Blinding: An Inference-Time Protocol for Auditing Prior Contamination in LLM-Assisted Analysis](260407_Epistemic_Blinding_Inference_Time_Protocol_Auditing_Prior_Contamination.md) · 260407 — named in Epistemic Blinding's own differentiation table; failure debugging vs silent-blending epistemic diagnosis

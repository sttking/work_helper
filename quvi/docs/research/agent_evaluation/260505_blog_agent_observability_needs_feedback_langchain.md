# Agent observability needs feedback to power learning

**Source** LangChain · 2026-05-05 · [original](https://www.langchain.com/blog/agent-observability-needs-feedback-to-power-learning) · Harrison Chase (LangChain)
**Difficulty** L2 · **Verdict** CORE

## Summary

- Traces alone cannot improve an agent; observability becomes a learning system only when trace (what happened) is combined with feedback (was it good).
- It separates agent improvement into three layers — model, harness, context — classifies feedback sources into four kinds, and lays out three capabilities an observability platform must have.
- Claude Code's regex-based frustration detection (scanning prompts for words like "wtf", "awful") shows not every feedback signal requires model inference.

## Progression
This post is a standalone item. It is a conceptual framing arguing that agent observability should expand from trace collection alone (LangSmith-style) to a trace+feedback combination, and its own contribution is combining a 4-source feedback taxonomy with the 3-layer improvement locations (model/harness/context). Unlike 「Tuning Deep Agents to Work Well with Different Models」 from the same LangSmith ecosystem, it addresses the production observability side rather than model fine-tuning.

- **prev** [Evaluating Agentic AI in the Wild: Failure Modes, Drift Patterns, and a Production Evaluation Framework](260502_Evaluating_Agentic_AI_In_The_Wild_Failure_Modes_PAEF.md) · 260502
- **next** [Validating agentic behavior when "correct" isn't deterministic](260506_blog_github_validating_agentic_behavior.md) · 260506
- **next** [Better Experiments with LLM Evals — A funnel, not a fork](260518_blog_spotify_llm_evals_funnel_not_fork.md) · 260518
- **peer** [The Missing Layer After Launch](260704_Blog_The_Missing_Layer_After_Launch.md) · 260704
- **theoretical_motivation** [Building uReview, Uber's Multi-Agent Code Review Engine — Will Bond & Ameya Ketkar, Uber](260828_Blog_Building_uReview_Ubers_Multi_Agent_Code_Review_Engine.md) · 260828

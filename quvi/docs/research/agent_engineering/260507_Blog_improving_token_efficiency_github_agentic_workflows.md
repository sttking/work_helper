# Improving token efficiency in GitHub Agentic Workflows

**Source** GitHub · 2026-05-07 · [original](https://github.blog/ai-and-ml/github-copilot/improving-token-efficiency-in-github-agentic-workflows/) · Landon Cox, Mara Kiefer (GitHub)
**Difficulty** L3 · **Verdict** CORE

## Summary

- Twelve weeks of production data on GitHub's own agentic workflows: cost accumulates invisibly until an API proxy logs tokens in one normalized schema across every framework and provider.
- Three levers do the work — pruning unused MCP tools, moving deterministic fetches out of the LLM loop, and an Effective Tokens metric that compares cost across model tiers.
- Nine of twelve workflows took recommendations and five had baselines to measure, the best falling 62% — while one misconfigured allowlist alone caused a 64-turn fallback loop.

## Progression
This post sits at the **observability·cost optimization** stage of the GitHub Agentic Workflows progression line. Where the platform's launch laid out the Continuous AI vision, and [Validating agentic behavior when correct isn't deterministic](../agent_evaluation/260506_blog_github_validating_agentic_behavior.md) the behavior-verification layer via PTA + dominator analysis, this piece organizes the same platform's **cost dimension** — a production discipline with regression monitoring via token accounting, MCP tool pruning, and the Effective Tokens metric. Where 「Notion's Token Town: 5 Rebuilds, 100+ Tools, MCP vs CLIs」 presented the MCP vs CLI tradeoff and progressive disclosure conceptually, this piece publishes the **quantitative evidence and actual saving figures** for that tradeoff.

- **prev** [Validating agentic behavior when "correct" isn't deterministic](../agent_evaluation/260506_blog_github_validating_agentic_behavior.md) · 260506
- **next** [Getting more from each token: How Copilot improves context handling and model routing](260617_Blog_Getting_More_From_Each_Token_How_Copilot_Improves_Context_Handling_And_Model_Routing.md) · 260617 — The immediate predecessor in the progression

# Choosing the Right Multi-Agent Architecture

**Source** LangChain · 2026-01-14 · [original](https://www.langchain.com/blog/choosing-the-right-multi-agent-architecture) · Sydney Runkle (LangChain) (the `blog.langchain.com` host now 301-redirects here)
**Difficulty** L3 · **Verdict** CORE

## Summary
- LangChain frames a choice among four multi-agent patterns — Subagents, Skills, Handoffs, Router — arguing only context limits and distributed development justify multiple agents.
- Each pattern is compared on model calls, token usage and parallelization per scenario, and the ranking flips between scenarios, so no pattern dominates.
- The recommendation is to start with a single agent and switch only at a clear limit; Anthropic's Opus 4 supervisor plus Sonnet 4 subagents beat a single Opus 4 by 90.2%.

## Progression
Building on [Building Effective Agents](241219_Building_Effective_Agents.md) defining five workflow patterns, [Benchmarking Multi-Agent Architectures](250616_blog_read_vs_write_multi_agent_split_debate.md) performing a quantitative τ-bench comparison, and [Multi-Agent Research System](250616_blog_read_vs_write_multi_agent_split_debate.md) applying orchestrator-worker in practice, this presents a systematic selection guide for the four patterns.

- **prev** [Building Effective Agents](241219_Building_Effective_Agents.md) · 241219
- **prev** [Recursive Language Models](../context_memory/260101_Recursive_Language_Models.md) · 260101
- **prev** [Read vs Write: The Multi-Agent Split Debate (4-post arc, 2025-06)](250616_blog_read_vs_write_multi_agent_split_debate.md) · 250616
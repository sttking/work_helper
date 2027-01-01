# Harness design for long-running application development

**Source** Anthropic · 2026-03-24 · [original](https://www.anthropic.com/engineering/harness-design-long-running-apps) · Prithvi Rajasekaran (Anthropic Labs)
**Difficulty** L3 · **Verdict** CORE

## Summary
- A multi-agent harness lets Claude autonomously produce frontend designs and full-stack applications from a brief of just 1-4 sentences.
- A GAN-inspired Planner-Generator-Evaluator split defeats self-evaluation bias; context resets with a structured handoff beat compaction for Sonnet 4.5, but were dropped on Opus 4.5.
- Every harness component encodes an assumption about what the model cannot do alone, so components should be stress-tested and removed as capability improves.

## Progression
After [Harness Engineering (250801)](250801_Harness_Engineering.md) defined the harness concept and presented the engineer's role as agent manager, [Effective Harnesses for Long-Running Agents (251126)](251126_Effective_Harnesses_For_Long_Running_Agents.md) presented the multi-session pattern for long-running agents (a two-stage initialization agent + coding agent, JSON-based feature tracking). This post adds a new harness pattern — **generator-evaluator separation and sprint contracts** — and, by presenting an "assumption stress testing" methodology that progressively removes harness components as model capability improves, shows an evolutionary perspective on harness engineering.

- **prev** [Effective Harnesses for Long-Running Agents](251126_Effective_Harnesses_For_Long_Running_Agents.md) · 251126
- **prev** [Harness Engineering](250801_Harness_Engineering.md) · 250801
- **prev** [Fast Regex Search: Indexing Text for Agent Tools](../context_memory/260323_blog_cursor_fast_regex_search_indexing_agent_tools.md) · 260323

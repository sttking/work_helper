# Running Subagents in the Background

**Source** LangChain · 2026-04-16 · [original](https://www.langchain.com/blog/running-subagents-in-the-background) · Hunter Lovell, Colin Francis (LangChain)
**Difficulty** L2 · **Verdict** CORE

## Summary
- The blocking pattern of inline subagents creates three limitations in long-running tasks: supervisor deadlock, limited information flow, and all-or-nothing execution.
- The async subagent pattern shifts from fire-and-forget to fire-and-steer — the supervisor gets a task ID immediately, keeps handling user requests, and can monitor and modify work mid-task.
- It is implemented as a framework-independent API specification on the Agent Protocol, supporting both LangSmith deployment and self-hosting.

## Progression
「Doubling Down on DeepAgents」 established the pluggable-backend structure of the subagent · long-running agent harness, and 「Deep Agents Deploy: an open alternative to Claude Managed Agents」 covered the deployment standard for Agent Protocol-based deployment · sandbox · memory ownership. On top of that, this post focuses on a **root-cause analysis of why inline subagents fail** (supervisor deadlock, blocked information flow, all-or-nothing) and the operating model of the async pattern ("fire-and-forget → fire-and-steer"), complementing the design-motivation side rather than the deployment mechanism.


# Multi-Agents: What's Actually Working

**Source** Cognition · 2026-04-22 · [original](https://cognition.ai/blog/multi-agents-working) · Walden Yan (Cognition)
**Difficulty** L2 · **Verdict** CORE

## Summary

- Cognition's rule from production is that multi-agent works when writes stay single-threaded and the extra agents contribute intelligence rather than action.
- Three patterns survived: a separate-context code-review loop, a smart-friend pattern where a weaker primary consults a stronger model, and manager-child delegation over MCP.
- The review loop is the strongest evidence — a reviewer in a clean context catches about 2 bugs per PR, 58% of them severe, alongside 8x enterprise Devin growth in six months.

## Progression
This post sits at the production-evidence point of the multi-agent orchestration progression. Following [「Building Effective Agents」(241219)](241219_Building_Effective_Agents.md) and [「Scaling Managed Agents: Decoupling the brain from the hands」(260204)](260204_blog_scaling_managed_agents_anthropic.md), which provided the theoretical·structural discussion, this piece presents **quantitative data** (2 bugs per PR, 58% severe, 8x enterprise growth) and **concrete architectural patterns** (context isolation, smart friend, manager-child via MCP) drawn from Cognition's proprietary production experience. Whereas [「Multi-Agent Systems as Finite State Machines」(250222)](250222_blog_multi_agent_systems_finite_state_machines.md) was an analysis from a state-space perspective, this piece is distinguished by using production-experienced phenomena such as **"context rot"** as the rationale for pattern selection.

- **prev** [Building Effective Agents](241219_Building_Effective_Agents.md) · 241219
- **prev** [Building Multi-Agent Systems with Finite State Machines](250222_blog_multi_agent_systems_finite_state_machines.md) · 250222
- **prev** [Scaling Managed Agents: Decoupling the brain from the hands](260204_blog_scaling_managed_agents_anthropic.md) · 260204
- **prev** [Context Rot: How Increasing Input Tokens Impacts LLM Performance](../context_memory/250714_context_rot.md) · 250714
- **prev** [Read vs Write: The Multi-Agent Split Debate (4-post arc, 2025-06)](250616_blog_read_vs_write_multi_agent_split_debate.md) · 250616 — the skeptical camp ratifies the read/write cut from production: 'writes single-threaded, reads parallel'
- **next** [Making Fable Cheaper Than Opus](260713_Blog_Making_Fable_Cheaper_Than_Opus.md) · 260713 — same-org: supplies the first-party per-run cost/score quantification the manager-child walk-back lacked

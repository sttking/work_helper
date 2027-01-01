# We removed 80% of our agent's tools

**Source** Vercel · 2025-12-22 · [original](https://vercel.com/blog/we-removed-80-percent-of-our-agents-tools) · Andrew Qu (Vercel)
**Difficulty** L3 · **Verdict** CORE

## Summary

- The Vercel team cut its d0 Text-to-SQL agent from more than 15 tools down to 2 (ExecuteCommand, ExecuteSQL) and performance actually improved.
- The core insight is that a complex tool system constrains the model's reasoning and adds maintenance burden.
- Giving direct filesystem access to well-organized semantic-layer files and letting the model explore them with Unix utilities proved more effective.

## Progression
Since [「Building effective agents」](241219_Building_Effective_Agents.md) laid out 5 workflow patterns and the ACI principles of tool design, the Anthropic series has emphasized sharpening tool definitions and making environmental constraints explicit. Building on the foundation laid just before this post by [「What 1,200 Production Deployments Reveal About LLMOps in 2025」](251219_What_1200_Production_Deployments_Reveal_About_LLMOps.md) — which synthesized from 1,200 cases that tool simplification and context compression are core operating principles — this post offers concrete empirical evidence: Vercel radically simplified its NL2SQL agent from 15 tools down to 2, shifted the tool burden onto environment design via the Cube semantic layer, and achieved an 80%→100% success rate.

- **prev** [Building Effective Agents](241219_Building_Effective_Agents.md) · 241219
- **prev** [Introducing advanced tool use on the Claude Developer Platform](251124_blog_advanced_tool_use_anthropic.md) · 251124
- **prev** [What 1,200 Production Deployments Reveal About LLMOps in 2025](251219_What_1200_Production_Deployments_Reveal_About_LLMOps.md) · 251219
- **next** [Testing if "bash is all you need"](260122_Testing_If_Bash_Is_All_You_Need.md) · 260122
- **next** [You Don't Know What Your Agent Will Do Until It's in Production](../agent_evaluation/260226_Agent_Observability_In_Production.md) · 260226
- **next** [Building monday.com Sidekick: why capable agents need more than just tools](260811_Blog_Building_Monday_Com_Sidekick_Why_Capable_Agents_Need_More_Than_Just_Tools.md) · 260811 — the less-is-more origin; tiled discovery is the hide-not-delete variant

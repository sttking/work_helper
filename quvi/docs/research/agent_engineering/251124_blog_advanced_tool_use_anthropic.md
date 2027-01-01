# Introducing advanced tool use on the Claude Developer Platform

**Source** Anthropic · 2025-11-24 · [original](https://www.anthropic.com/engineering/advanced-tool-use) · Bin Wu et al. (Anthropic)
**Difficulty** L3 · **Verdict** CORE

## Summary
- Anthropic ships three beta tool-use features that attack the tool layer's real bottlenecks rather than the model: discovery cost, execution round-trips, and call accuracy.
- Tool Search defers schema loading so tools are found on demand; Programmatic Tool Calling has Claude write Python in a sandbox so intermediate results never enter the context.
- Tool Use Examples supply few-shot call patterns a JSON schema cannot express, and the three compose hierarchically — discover the tool, execute it cheaply, call it correctly.

## Progression
[Building Effective Agents](241219_Building_Effective_Agents.md) established the principle that tool design deserves as much investment as HCI, and 「Building Agents with Model Context Protocol」 proposed tool standardization via MCP's three interfaces (Tools/Resources/Prompts); this post is the result of Anthropic **redesigning the tool-calling mechanism itself at the platform level**. Tool Search's deferred loading addresses the context-overhead problem of tool schemas, Programmatic Tool Calling addresses the round-trip and intermediate-result-pollution problem, and Tool Use Examples addresses the expressiveness limit of schemas, respectively.

- **prev** [Building Effective Agents](241219_Building_Effective_Agents.md) · 241219
- **next** [We Removed 80% of Our Agent's Tools](251222_We_Removed_80_Percent_Of_Tools.md) · 251222
- **next** [Developer's Guide to Building ADK Agents with Skills](260401_blog_developers_guide_building_adk_agents_with_skills_google.md) · 260401
- **next** [LDP: An Identity-Aware Protocol for Multi-Agent LLM Systems](260309_LDP_Identity_Aware_Protocol_Multi_Agent_LLM.md) · 260309
- **next** [General Agent Evaluation](../agent_evaluation/260226_General_Agent_Evaluation.md) · 260226

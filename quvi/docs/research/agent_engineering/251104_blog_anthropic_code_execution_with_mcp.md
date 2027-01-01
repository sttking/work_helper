# Code execution with MCP: Building more efficient agents

**Source** Anthropic · 2025-11-04 · [original](https://www.anthropic.com/engineering/code-execution-with-mcp) · Adam Jones, Conor Kelly (Anthropic)
**Difficulty** L3 · **Verdict** CORE

## Summary
- Connecting an agent to thousands of MCP tools wastes context twice: every tool definition preloads before the request is read, and intermediate results flow through the model repeatedly.
- Present the servers as code on a filesystem and let the agent write code against them — definitions read on demand, large results filtered locally, 150K tokens down to 2K in the worked case.
- The side effects matter as much: loops and conditionals in code save agent turns, intermediate data never enters context, and saved functions accumulate as reusable skills.

## Progression
「Writing Tools for Agents (250911)」 covered the principles of MCP tool design, and 「Claude Code Best Practices (250701)」 presented a general-purpose usage guide for Claude Code. This post focuses on the **token-efficiency problem** that arises when the number of MCP tools scales to hundreds-to-thousands, and proposes a fundamental solution via a code-execution environment.

- **next** [How Agents Can Use Filesystems](../context_memory/251121_Agents_Filesystems_Context_Engineering.md) · 251121
- **next** [A Formal Hierarchical Architecture for Agentic Orchestration with Stack-Based Execution and Lazy Discovery](260713_Paper_A_Formal_Hierarchical_Architecture_For_Agentic_Orchestration.md) · 260713 — lazy tool loading pragmatically; this formalizes as tree traversal cost bound
- **next** [The expanding toolkit](260508_Blog_The_Expanding_Toolkit.md) · 260508 — code-as-interface argument now shipped as a first-party hosted sandbox collapsing the loop into one API turn
- **see also** [Building a Better LiteParse Skill with Evals](260615_Blog_Building_A_Better_Liteparse_Skill_With_Evals.md) · 260615
- **theoretical_motivation** [The 100-Tool Agent Is a Trap](../context_memory/260628_Blog_The_100_Tool_Agent_Is_A_Trap.md) · 260628

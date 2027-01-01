# Architectural Design Decisions in AI Agent Harnesses

**Source** arXiv preprint · 2026-04-20 · [original](https://arxiv.org/abs/2604.18071) · Hu Wei
**Difficulty** L3 · **Verdict** CORE

## Abstract

**As an empirical validation of the line of work in which [Natural Language Agent Harnesses (260326)](260326_Natural_Language_Agent_Harnesses.md) academically formalized the portable NLAH artifact + IHR runtime, this paper analyzes 70 public agent projects to derive 5 design dimensions and 5 architectural patterns, mapping NLAH's design space with data.**

This work systematically studies the architectural design decisions of the reusable non-LLM engineering infrastructure surrounding the LLM in AI agent systems (tool mediation, context handling, delegation, safety control, orchestration). It conducts a protocol-guided empirical study analyzing source code and technical documentation across 70 public agent-system projects, deriving (1) recurring design-decision dimensions, (2) the co-occurrence structure among decisions, and (3) typical architectural patterns. It identifies **5 recurring design dimensions** (subagent architecture, context management, tool systems, safety mechanisms, orchestration), finds that file-persistent/hybrid/hierarchical context strategies prevail, and that registry-based tool systems dominate while MCP/plugin-based extension is on the rise. The co-occurrence analysis confirms that deeper coordination pairs with more explicit context service, and stronger execution environment pairs with more structured governance. It synthesizes **5 recurring architectural patterns** (lightweight tools, balanced CLI framework, multi-agent orchestrator, enterprise system, scenario-verticalized project).

## Progression
- **prev** [Natural-Language Agent Harnesses](260326_Natural_Language_Agent_Harnesses.md) · 260326
- **next** [Continually improving our agent harness](260430_blog_cursor_continually_improving_agent_harness.md) · 260430
- **next** [The Empire, Long Divided, Must Unite: Architectural Convergence in Three LLM Agent Harnesses](260825_Paper_The_Empire_Long_Divided_Must_Unite_Architectural_Convergence_In_Three_LLM_Agent_Harnesses.md) · 260825 — 70-project design-decision mining fixing essentially the same element set with far more data
- **peer** [The Devil Is in the Interface: Evaluating How Tool Architecture Shapes Coding Agent Behavior](260811_Paper_The_Devil_Is_In_The_Interface_Evaluating_How_Tool_Architecture_Shapes_Coding_Agent_Behavior.md) · 260811
- **theoretical_motivation** [The Scaffolding Matters More Than the Interface: A Controlled Comparison of MCP and CLI Tool Use Across Seven Agent Scaffoldings, Five Language Models, and One Software Task](260809_Paper_The_Scaffolding_Matters_More_Than_The_Interface_MCP_Vs_CLI_Across_Seven_Agent_Scaffoldings.md) · 260809

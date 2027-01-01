# A Taxonomy of Runtime Faults in Model Context Protocol Servers

**Source** arXiv preprint · 2026-06-04 · [original](https://arxiv.org/abs/2606.05339) · Joshua Owotogbe, Indika Kumara, Willem-Jan van den Heuvel (**Jheronimus Academy of Data Science / Tilburg University**); Damian Andrew Tamburri (JADS + **University of Sannio**, Italy); Antonio Ken Iannillo (**University of Luxembourg**); Roberto Natella (**University of Naples Federico II**)
**Difficulty** L2 · **Verdict** CORE

## Abstract
The Model Context Protocol (MCP) has become the standard seam through which agents access external tools and data sources, but MCP servers produce runtime faults at a variety of points — protocol interaction, tool invocation, schema enforcement, state management, and more. This paper presents the first taxonomy that empirically classifies *runtime faults that arise during normal operation* themselves, rather than security vulnerabilities. Analyzing 837 MCP-specific runtime-fault discussion threads collected from 473 actively maintained MCP server repositories on GitHub via bottom-up open coding, the authors built a hierarchical taxonomy of **11 primary categories / 27 subcategories / 73 leaf-level fault types**. Validation via a survey of 55 MCP server developers showed that respondents had actually experienced, on average, 20 of the 27 subcategories, and no category went unobserved. Representative faults include silent misconfiguration, where "a configuration parameter accepted without being enforced at runtime induces unintended default behavior."

## Progression
- **prev** [Formal Semantics for Agentic Tool Protocols: A Process Calculus Approach](260325_Formal_Semantics_Agentic_Tool_Protocols_Process_Calculus.md) · 260325
- **peer** [Information Fidelity in Tool-Using LLM Agents: A Martingale Analysis of MCP](260210_Information_Fidelity_Tool_Using_LLM_Agents.md) · 260210

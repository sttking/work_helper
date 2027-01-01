# Formal Semantics for Agentic Tool Protocols: A Process Calculus Approach

**Source** arXiv · 2026-03-25 · [original](https://arxiv.org/abs/2603.24747) · Andreas Schlapbach
**Difficulty** L4 · **Verdict** CORE

## Abstract

The emergence of LLM agents that can call tools has made the formal verification of agent protocols urgently necessary.
**As an extension of Information Fidelity (260210) in the AA(paper)-2 progression, which analyzed error propagation in MCP tool calls, this is a formal approach that proves the structural equivalence of SGD and MCP via process calculus and identifies the expressiveness limits of MCP.**
Two paradigms dominate this area: Schema-Guided Dialogue (SGD), a research framework for zero-shot API generalization, and the Model Context Protocol (MCP), an industry standard for agent-tool integration. Both enable dynamic service discovery through schema descriptions, yet their formal relationship remains unexplored. Building on prior work that established the conceptual convergence of these paradigms, this paper presents the first process calculus formalization of SGD and MCP and proves that they are structurally bisimilar under a well-defined mapping Φ. However, it shows that the inverse mapping Φ⁻¹ is partial and lossy, revealing a significant gap in MCP's expressiveness. Through bidirectional analysis, it identifies five principles — semantic completeness, explicit action boundaries, failure mode documentation, progressive disclosure compatibility, inter-tool relationship declaration — as the necessary and sufficient conditions for full behavioral equivalence. It formalizes these principles as MCP+, a type-system extension, and proves that MCP+ is isomorphic to SGD. This work provides the first formal foundation for verified agent systems and establishes schema quality as a provable safety property.

## Progression
- **next** [A Taxonomy of Runtime Faults in Model Context Protocol Servers](260604_Paper_A_Taxonomy_Of_Runtime_Faults_In_Model_Context_Protocol_Servers.md) · 260604
- **next** [KiroLean: Lean-Checked Contracts for Context, Memory, and Tool Use in Agent Harnesses](../context_memory/261221_Paper_Kirolean_Lean_Checked_Contracts_For_Context_Memory_And_Tool.md) · 261221 — formal treatment moves from the tool protocol (process calculus over MCP) to the running harness (Lean models tested against the code)

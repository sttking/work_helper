# LDP: An Identity-Aware Protocol for Multi-Agent LLM Systems

**Source** arXiv · 2026-03-09 · [original](https://arxiv.org/abs/2603.08852) · Sunil Prakash (Indian School of Business, Hyderabad)
**Difficulty** L2 · **Verdict** CORE
- **Code**: https://github.com/sunilp/ldp-protocol · experiments: https://github.com/sunilp/ldp-research

## Abstract

Pointing out that existing multi-agent protocols (A2A, MCP) omit model-level characteristics, this paper proposes **LDP**, an identity-aware communication protocol with five core mechanisms. It includes an identity card (20+ structured fields), 6-stage progressive payload negotiation, governed sessions, structured provenance, and trust domains, and it is evaluated by implementing it as a plugin in the JamJet agent runtime. The semantic frame payload reduces tokens by 37% (p=0.031), and metadata-based routing achieves a ~12x latency reduction on easy tasks. As a notable finding, it empirically demonstrates the provenance paradox: **unverified confidence metadata actually degrades quality**.

## Progression
- **prev** [Introducing advanced tool use on the Claude Developer Platform](251124_blog_advanced_tool_use_anthropic.md) · 251124
- **prev** [Securing Agents in Production: Agentic Runtime](260122_Securing_Agents_In_Production_Agentic_Runtime.md) · 260122 — production agent security: 5-dim runtime hardening (Rubix K8s, 260122) -> LDP protocol-level trust domains + lightweight plugin
- **prev** [Information Fidelity in Tool-Using LLM Agents: A Martingale Analysis of MCP](260210_Information_Fidelity_Tool_Using_LLM_Agents.md) · 260210 — tool-call error: martingale propagation analysis (260210) -> LDP protocol-design prevention (identity routing/fallback/provenance)
- **see also** [Agent Identity Protocol (AIP): Decentralized Identity and Delegation for AI Agents](../zero_trust/260610_Blog_Agent_Identity_Protocol_AIP_Decentralized_Identity_and_Delegation_for_AI_Agents.md) · 260610

# Announcing the Agentic Resource Discovery Specification

**Source** Google Developers · 2026-06-17 · [original](https://developers.googleblog.com/announcing-the-agentic-resource-discovery-specification/) · Junjie Bu (Senior Staff Software Engineer), Srinivas Krishnan (Distinguished Software Engineer) — Google
**Difficulty** L2 · **Verdict** KEEP

## Summary

- Agentic Resource Discovery is announced as an open specification for agents to publish, discover and verify capabilities across the open web rather than inside a single ecosystem.
- Two primitives carry it: a Catalog each organization publishes under its own domain, and a Registry that crawls and indexes those catalogs to answer an agent's discovery query.
- The trust anchor is domain ownership itself, so one cross-protocol catalog covering MCP, A2A and OpenAPI can be verified before connecting without any new central authority.

## Progression
The lineage around standards for how agents reach external capabilities has moved from *connection mechanisms* to *discovery and trust mechanisms*. 「Building Agents with Model Context Protocol」, alongside MCP's tool/resource/prompt primitives, presented an official registry API and a `.well-known/mcp.json` endpoint as roadmap items, foreshadowing *server discovery within a single protocol*. Meanwhile 「Developer's Guide to AI Agent Protocols」 cataloged the heterogeneous protocol landscape in which MCP, A2A, and OpenAPI *coexist side by side*, and 「One Registry to Rule them All」 tied that landscape together *inside a single enterprise organization* with a central MCP/A2A/Use Case registry plus CI/CD auto-publishing to address governance. This piece advances that flow along two axes — (1) it lifts discovery from *within a single protocol and single organization* to **web-scale and cross-protocol** (MCP/A2A/OpenAPI in one catalog), and (2) it shifts trust from depending on registry asset metadata to taking **domain ownership as the cryptographic root of trust**, embedding publisher-identity verification into the act of discovery. One Registry's "CI/CD auto-publishes metadata" is generalized federatively in ARD to "a `.well-known` file under the domain is itself self-publishing".

- **next** [Discovery with trust: How we are connecting the agentic web with ARD and AI Catalog](261214_Blog_Discovery_With_Trust_How_We_Are_Connecting_The_Agentic_Web_With_ARD_And_AI_Catalog.md) · 261214 — domain ownership as the only trust anchor; widened to SPIFFE/DID/ANS and switchboard pointer records, with discovery authorized apart from execution
- **see also** [Agents Rule of Two: A Practical Approach to AI Agent Security](251031_Agents_Rule_Of_Two_Practical_AI_Agent_Security.md) · 251031

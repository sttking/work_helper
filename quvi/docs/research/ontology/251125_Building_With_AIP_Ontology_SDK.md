# Building with Palantir AIP: The Ontology Software Development Kit

**Source** Palantir · 2025-11-25 · [original](https://blog.palantir.com/building-with-palantir-aip-the-ontology-software-development-kit-823fe5ac7aae) · Chad Wahlquist (Palantir, Forward Deployed Architect)
**Difficulty** L3 · **Verdict** CORE
- **Format**: an **8-min written walkthrough** accompanying a screen-recorded demo (the author refers to "my last video"); **it contains no code listings at all** — every code block previously in this document was invented (see the verification note)

## Summary
- The OSDK generates a custom SDK for your business straight from a Foundry ontology definition — "an SDK of your ontology is an SDK of your business, using the language of your business."
- Packaging is NPM for TypeScript, Pip or Conda for Python, or plain cURL calls, with auto-generated documentation in those same three flavors.
- The demo extends the Titan Industries ontology with plant events, sensor tasks and satellites, picking a satellite via an LLM-backed function and writing the tasking back through an Action.

## Progression
Where [「Ontology-Oriented Software Development」](251124_Ontology_Oriented_Software_Development.md) laid out the OOSD paradigm and the "Translate Once" principle theoretically, this article shows — through a hands-on demo — the concrete realization of that vision: OSDK's code-generation workflow, type-safe bindings, and dual-scope security model.

- **prev** [Building with AIP: Semantic Search](231129_Building_With_AIP_Semantic_Search.md) · 231129
- **prev** [Connecting AI to Decisions with the Palantir Ontology](251124_Connecting_AI_To_Decisions_With_Ontology.md) · 251124
- **prev** [Ontology-Oriented Software Development](251124_Ontology_Oriented_Software_Development.md) · 251124
- **prev** [Building with AIP: Logic Tools for RAG/OAG](251124_Building_With_AIP_Logic_Tools_RAG_OAG.md) · 251124
- **prev** [Building with AIP: Data Tools for RAG/OAG](240207_Building_With_AIP_Data_Tools_RAG_OAG.md) · 240207
- **next** [How Palantir AIP Enables UNS for Industry AI](251126_AIP_Enables_UNS_For_Industry_AI.md) · 251126
- **next** [Deliver reliable AI with the dbt Semantic Layer and dbt MCP Server](260205_blog_dbt_semantic_layer_mcp_server_reliable_ai.md) · 260205
- **next** [Autonomous AI Without a Semantic Layer Is Just Expensive Guessing](260305_blog_autonomous_ai_without_semantic_layer_expensive_guessing.md) · 260305

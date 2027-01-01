# An Alternate Agentic AI Architecture (It's About the Data)

**Source** arXiv preprint · 2026-04-23 · [original](https://arxiv.org/abs/2604.21413) · Fabian Wenz, Felix Treutwein, Kai Arenja, Çagatay Demiralp, Michael Stonebraker
**Difficulty** L3 · **Verdict** CORE

## Abstract

For the past several years, the "agentic AI" discourse has rested on the assumption that the LLM is an orchestrator that dynamically selects tools, issues sub-queries, and synthesizes results. This paper rejects that assumption head-on — arguing that the enterprise problem is not a reasoning deficit but a **data integration problem**. Enterprise data is scattered across heterogeneous systems (DBs, documents, external services), each with its own query language, schema, access control, and performance constraints, yet text-centric LLM architectures treat them merely as a corpus or a black-box tool. The authors propose the RUBICON architecture and its core, **AQL (Agentic Query Language)** — an explicit query algebra of Find/From/Where. AQL enforces access control, schema alignment, and result normalization through source-specific wrappers; every intermediate result is inspectable and the query plan is auditable. The proposition is simple: enterprise AI is not a prompt-engineering problem but a systems problem. By reintroducing explicit query structure, wrapper-based mediation, and **cost-based optimization**, the authors claim to obtain the breadth of agentic search while preserving traceability, determinism, and trust in enterprise environments.

## Progression
- **next** [The Third Restructuring of Software Form: From the Three-Tier Architecture to Storage, Models, and Agents](../foundations/260820_Paper_The_Third_Restructuring_Of_Software_Form_From_The_Three_Tier_Architecture_To_Storage_Models_And_Agents.md) · 260820
- **prev** [Mask-Mediator-Wrapper: A revised mediator-wrapper architecture for heterogeneous data source integration](220825_Paper_Mask_Mediator_Wrapper_Revised_Mediator_Wrapper_Architecture.md) · 220825 — RUBICON proposes reinstating exactly this decomposition for LLM agents: constrained per-source interfaces, an IR layer, and cost-based integration
- **rival** [Semantic Operators: A Declarative Model for Rich, AI-based Data Processing](../nl2sql/240716_Paper_Semantic_Operators_Declarative_Model_For_Rich_AI_Based_Data_Processing.md) · 240716 — RUBICON benchmarks against LOTUS and reports +14.7% accuracy with 98.6% lower token cost, arguing a table-centric IR beats the semantic-operator algebra on enterprise data

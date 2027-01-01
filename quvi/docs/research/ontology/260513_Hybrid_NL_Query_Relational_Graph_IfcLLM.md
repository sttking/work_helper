# A Hybrid Framework for Natural Language Querying of IFC Models with Relational and Graph Representations

**Source** arXiv preprint · 2026-05-13 · [original](https://arxiv.org/abs/2605.13236) · Rabindra Lamsal, Sisi Zlatanova, Haowen Xu, Yafei Sun, Johnson Xuesong Shen
**Difficulty** L2 · **Verdict** CORE
- **Title note**: this document's title is the **v1** title. v2 retitled the paper **"IfcLLM: Natural Language Querying of IFC Models through Complementary Relational and Graph Representations."** The `260513` filename prefix matches v1's submission date, so the pairing is internally consistent — but any citation should be aware the current arXiv title differs.

## Abstract

IFC (Industry Foundation Classes) is central to building data exchange across the lifecycle — design, construction, facility management, Digital Twin integration — but its "complex, deeply nested schema" means operational stakeholders need access without specialist knowledge, motivating natural language interfaces. The stated gap: "existing LLM-based querying approaches typically rely on a **single data representation, which is not equally suited to attribute retrieval and spatial reasoning**."

**IfcLLM** combines complementary **relational** and **graph** representations, **routing each query type to the more suitable backend**. An LLM agent integrates both through **iterative retry-and-refine** reasoning, "recovering from failures without user input." Evaluated across three IFC models on **30 query scenarios each**, first-attempt accuracy is **93.3%–100%**, with all failed queries resolved via a fallback LLM. Built on an open-weight LLM to support **local deployment in data-sensitive AEC settings**.

> ⚠️ **Read the headline against the ablation (§5.3, §6.1).** The paper is unusually candid: "relational querying alone is sufficient to achieve correct results on the evaluated query set, **provided iterative reasoning is used**." The graph layer "is **not introduced to fix errors that the relational layer cannot handle**, but to provide a more natural and computationally lighter representation for spatial traversal" — worth roughly **half the tokens**. The component that buys accuracy is the **iterative loop**, not the second representation.

## Progression
- **next** [Rewriting Ontology-Mediated Property Graph Queries into GQL](260820_Paper_Rewriting_Ontology_Mediated_Property_Graph_Queries_Into_GQL.md) · 260820

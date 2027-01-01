# Hierarchical Long-Term Semantic Memory for LinkedIn's Hiring Agent

**Source** arXiv preprint (LinkedIn) · 2026-04-29 · [original](https://arxiv.org/abs/2604.26197) · Zhentao Xu, Shangjing Zhang, Emir Poyraz et al. (LinkedIn)
**Difficulty** L3 · **Verdict** KEEP

## Abstract

**Where 「Memanto」(260423) showed the potential of typed semantic memory as a universal layer, this paper validates hierarchical long-term memory at production scale in the operation of LinkedIn's Hiring Agent.**

It addresses the five industrial challenges of long-term semantic memory for deploying LinkedIn's Hiring Assistant agent to production — scalability, low-latency retrieval, privacy, cross-domain generalizability, and observability. HLTM (Hierarchical Long-Term Semantic Memory) organizes text data into a schema-aligned memory tree to capture semantic knowledge at multiple granularities, simultaneously providing scalable ingestion, privacy-aware storage, low-latency retrieval, and transparent provenance. It includes an adaptation mechanism for generalizing to a variety of use cases. In LinkedIn's internal evaluation, it improved answer correctness and retrieval F1 by more than 10% and improved the query/indexing latency Pareto frontier, and was deployed to a production hiring workflow.

## Progression
- **prev** [Memanto: Typed Semantic Memory with Information-Theoretic Retrieval for Long-Horizon Agents](260423_Memanto_Typed_Semantic_Memory_Information_Theoretic_Retrieval_Long_Horizon_Agents.md) · 260423 — LLM-5 production/typed semantic-memory line
- **next** [From Unstructured Recall to Schema-Grounded Memory: Reliable AI Memory via Iterative, Schema-Aware Extraction](260430_Schema_Grounded_Memory_Reliable_AI_Memory_via_Iterative_Schema_Aware_Extraction.md) · 260430 — LLM-5 production/typed semantic-memory line
- **next** [CALMem: Application-Layer Dual Memory for Conversational AI](260520_Paper_CALMem_Application_Layer_Dual_Memory_Conversational_AI.md) · 260520

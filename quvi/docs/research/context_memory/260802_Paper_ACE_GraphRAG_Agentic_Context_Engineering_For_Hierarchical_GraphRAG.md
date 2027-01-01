# ACE-GraphRAG: Agentic Context Engineering for Hierarchical GraphRAG

**Source** arXiv preprint · 2026-08-02 · [original](https://arxiv.org/abs/2608.01269) · Yongfeng Huang, Yuren Lai, Ruiying Chen, Haoyu Huang, Mingming Zhao, James Cheng (affiliations not listed on the arXiv abstract page)
**Difficulty** L3 · **Verdict** KEEP

## Abstract

Hierarchical GraphRAG organizes a corpus at **multiple levels of granularity**, but **fixed context construction** may fail to translate those multi-resolution representations into a context suited to the *current* query — the paper names this the **representation–inference gap**. **ACE-GraphRAG** is an **inference-time context policy layer** that supplements and adapts the initial context, formulating construction as a **policy** over gap-aware refinement, retrieval branches, and task-conditioned adaptation. **Parallel Differential Retrieval** gathers supplementary evidence from a **depth-oriented factual** branch and a **breadth-oriented semantic** branch; the increments are consolidated into the initial context **while preserving provenance and abstraction levels**. **Full-ACE** applies the whole policy uniformly per task family; **Adaptive-ACE** selects task- and topology-specific policies per query. Evaluated on **HotpotQA, 2WikiMultiHopQA and four UltraDomain subsets** across multi-hop QA and query-focused summarization: **Full-ACE beats the evaluated RAG and GraphRAG baselines on both task families**, and **Adaptive-ACE further improves multi-hop QA and is preferred over Full-ACE on all four UltraDomain subsets**. Ablation and topology analyses support treating context construction as a **query- and task-dependent inference policy** rather than a fixed procedure.

## Progression
- **prev** [Agentic Context Engineering: Evolving Contexts for Self-Improving Language Models](251006_Paper_ACE_Agentic_Context_Engineering_Evolving_Contexts_Self_Improving.md) · 251006 — agentic context construction applied per query over a graph hierarchy instead of an accumulating playbook
- **rival** [AutoIndex: Learning Representation Programs for Retrieval](260721_Paper_AutoIndex_Learning_Representation_Programs_For_Retrieval.md) · 260721 — inference-time granularity policy vs learned indexing-time representation program
- **peer** [Noesis: Bidirectional Graph-RAG with Adaptive Parallelism and Cross-Knowledge-Base Semantic Discovery](260816_Paper_Noesis_Bidirectional_Graph_RAG_With_Adaptive_Parallelism_And_Cross_Knowledge_Base_Semantic_Discovery.md) · 260816

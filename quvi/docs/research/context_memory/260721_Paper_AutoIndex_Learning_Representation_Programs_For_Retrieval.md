# AutoIndex: Learning Representation Programs for Retrieval

**Source** arXiv preprint · 2026-07-21 · [original](https://arxiv.org/abs/2607.18603) · Sam O'Nuallain, Nithya Rajkumar, Ramya Narayanasamy, Hanna Jiang, Shreyas Chaudhari, Andrew Drozdov
**Difficulty** L3 · **Verdict** CORE

## Abstract
AutoIndex moves the **optimized object** in a retrieval system from the retriever, the reranker, or a handful of preprocessing hyperparameters to the **indexing-time document representation program** itself — an executable transformation that slices, enriches, normalizes, reweights, or reorganizes documents *before* they are indexed. The search is agentic and validation-guided: at each iteration, agents **diagnose failures of the current program**, synthesize candidate updates, and keep only updates that measurably improve retrieval quality under the resulting index. The evaluation is deliberately austere — **BM25 is held fixed across every experiment**, so all gains are attributable to the representation program rather than to retriever tuning. On CRUMB (a benchmark of heterogeneous retrieval tasks), learned programs beat a static full-document BM25 baseline on **all 8 tasks**, averaging **+8.4% Recall@100** and **+8.3% nDCG@10**, with best-case gains of **+30.5%** and **+43.6%**. The framing claim is that document representation should not be a fixed preprocessing choice made before retrieval begins, but an explicit optimization target.

## Progression
- **prev** [Introducing Contextual Retrieval](240919_Blog_introducing_contextual_retrieval_anthropic.md) · 240919
- **prev** [GEPA: Reflective Prompt Evolution Can Outperform Reinforcement Learning](250725_Paper_GEPA_Reflective_Prompt_Evolution_Outperform_RL.md) · 250725
- **prev** [Adaptive Chunking: Optimizing Chunking-Method Selection for RAG](260326_Adaptive_Chunking_Optimizing_Chunking_Method_Selection_RAG.md) · 260326
- **prev** [ContextRAG: Extraction-Free Hierarchical Graph Construction for Retrieval-Augmented Generation](260520_Paper_ContextRAG_Extraction_Free_Hierarchical_Graph_RAG.md) · 260520
- **rival** [ACE-GraphRAG: Agentic Context Engineering for Hierarchical GraphRAG](260802_Paper_ACE_GraphRAG_Agentic_Context_Engineering_For_Hierarchical_GraphRAG.md) · 260802 — inference-time granularity policy vs learned indexing-time representation program
- **peer** [Exploring Static Embedding Retrieval](260801_Blog_Exploring_Static_Embedding_Retrieval.md) · 260801

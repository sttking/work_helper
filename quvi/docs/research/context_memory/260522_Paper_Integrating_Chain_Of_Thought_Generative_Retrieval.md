# Integrating Chain-of-Thought into Generative Retrieval: A Preliminary Study

**Source** arXiv preprint · 2026-05-22 · [original](https://arxiv.org/abs/2605.22358) · Wenhao Zhang, Ruihao Yu, Yi Bai, Zhumin Chen, Pengjie Ren† — all **Shandong University, Qingdao, China** (†corresponding). *(Corrected: affiliations are stated on the paper's title page.)*
**Difficulty** L3 · **Verdict** CORE

## Abstract
Generative retrieval (GR) shows competitive performance on standard retrieval benchmarks, but existing methods map a query directly to a docid and operate without intermediate deliberation, so they are limited on complex queries that require multi-step reasoning. This paper proposes ThinkGR as the first preliminary study integrating chain-of-thought (CoT) into generative retrieval — a unified framework that interleaves CoT and docid generation within a single generative process to enable iterative thinking·retrieval. To bridge the gap between free-form thought generation and structured retrieval targets, it designs (1) a hybrid decoding strategy that dynamically switches between unconstrained thought generation and constrained docid decoding, and (2) a 2-phase training that first aligns the thought-retrieval pattern via supervised fine-tuning, then optimizes thought quality via retrieval-grounded reinforcement learning. Across four multi-hop retrieval benchmarks, ThinkGR achieves state-of-the-art with an average +6.86% performance gain, opening a new path to strengthening generative retrieval with explicit deliberation capability.

## Progression
- **prev** [REALM: Retrieval-Augmented Language Model Pre-Training](200210_REALM_Retrieval_Augmented_Language_Model_Pre_Training.md) · 200210
- **prev** [Precise Zero-Shot Dense Retrieval without Relevance Labels (HyDE)](221220_HyDE_Precise_Zero_Shot_Dense_Retrieval.md) · 221220
- **prev** [RAG is dead, long live agentic retrieval](250529_Blog_llamaindex_rag_is_dead_agentic_retrieval.md) · 250529
- **prev** [Scaling Retrieval-Augmented Reasoning with Parallel Search and Explicit Merging](260513_Paper_Scaling_Retrieval_Augmented_Reasoning_Parallel_Search_Explicit_Merging.md) · 260513

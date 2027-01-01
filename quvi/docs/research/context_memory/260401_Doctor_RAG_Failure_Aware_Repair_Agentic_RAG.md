# Doctor-RAG: Failure-Aware Repair for Agentic Retrieval-Augmented Generation

**Source** arXiv preprint · 2026-04-01 · [original](https://arxiv.org/abs/2604.00865) · Shuguang Jiao, Chengkai Huang, Shuhan Qi, Xuan Wang, Yifan Li, Lina Yao
**Difficulty** L2 · **Verdict** CORE

## Abstract

The paper proposes Doctor-RAG, a unified framework that diagnoses failures arising in agentic RAG systems and repairs them at minimal cost. Unlike the conventional full-rerun strategy, it performs trajectory-level failure diagnosis and localization, classifying errors according to a coverage-gated taxonomy and identifying the earliest failure point in the reasoning trajectory. It then performs tool-conditioned local repair only at that failure point, reusing the verified reasoning prefix and retrieved evidence as much as possible. On three multi-hop QA benchmarks — HotpotQA, 2WikiMultihopQA, and MuSiQue — it substantially improves accuracy while reducing reasoning token consumption by 35% versus rerun.

## Progression
- **prev** [RAG is dead, long live agentic retrieval](250529_Blog_llamaindex_rag_is_dead_agentic_retrieval.md) · 250529
- **next** [DOTRAG: Retrieval-Time Reasoning Along Paths](260520_Paper_DOTRAG_Retrieval_Time_Reasoning_Along_Paths.md) · 260520
- **peer** [Dissecting Agentic RAG: A Component Ablation for Multi-Hop QA with a Local 7B Model](260619_Paper_Dissecting_Agentic_RAG_A_Component_Ablation_For_Multi_Hop_QA_With_A_Local_7B_Model.md) · 260619
- **see also** [Bayesian Uncertainty Propagation for Agentic RAG Pipelines: A Proof-of-Concept Study on Multi-Hop Question Answering](260701_Paper_Bayesian_Uncertainty_Propagation_Agentic_RAG_Pipelines_Multi_Hop_QA.md) · 260701

# Why Retrieval-Augmented Generation Fails: A Graph Perspective

**Source** arXiv preprint · 2026-05-13 · [original](https://arxiv.org/abs/2605.14192) · Kai Guo, Xinnan Dai, Zhibo Zhang, Nuohan Lin, Shenglai Zeng, Haoyu Han, Jiliang Tang (**Michigan State University**); Jie Ren (**MIT**)
**Difficulty** L4 · **Verdict** CORE

## Abstract

Analyzes, from a graph perspective, why RAG systems produce wrong answers despite access to external information. Using **circuit tracing**, it builds an **attribution graph** that traces information flow along transformer layers and analyzes it across multiple QA benchmarks. Result: **correct predictions** show deeper reasoning paths, distributed evidence flow, and structured local connectivity, whereas **failed predictions** show shallower, fragmented, and overly concentrated evidence flow. Building on this diagnosis, it develops a graph-based error-detection framework and, via targeted intervention, strengthens question-constrained evidence grounding to improve the integration of retrieved information.

**Scale and scope**, which bound everything below: the analysis runs on **LLaMA-3 8B Instruct** (with Qwen-3 8B as an appendix confirmation) over three multi-hop QA benchmarks — **HotpotQA, 2WikiMultihopQA, MuSiQue** — with a **balanced 500 correct / 500 incorrect** set of attribution graphs per dataset, correctness labelled by an external LLM judge (**Gemini-2.5-Flash-Lite**). No frontier model is analysed; circuit tracing at this granularity is not currently tractable at that size.

## Progression
- **prev** [RAGAS: Automated Evaluation of Retrieval Augmented Generation](230926_RAGAS_Automated_Evaluation_Retrieval_Augmented_Generation.md) · 230926 — RAGAS end-to-end metrics (faithfulness/answer correctness) -> circuit-tracing attribution graph diagnoses internal information flow
- **next** [STAR: Semantic-Tuned and Tail-Adaptive Retriever for Graph-Augmented Generation](260520_Paper_STAR_Semantic_Tuned_Tail_Adaptive_Retriever_Graph_Augmented_Generation.md) · 260520
- **next** [Mechanistic Attention Guidance for Agent Memory Refinement](260720_Paper_Mechanistic_Attention_Guidance_For_Agent_Memory_Refinement.md) · 260720 — mechanistic diagnosis promoted here to a supervision signal

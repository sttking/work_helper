# BIRD-History: A Benchmark for History-Driven Text-to-SQL with Fine-Grained Knowledge Annotations

**Source** Findings of EMNLP 2026 · 2026-08-29 · [original](https://arxiv.org/abs/2608.29345) · Yunfan Zhou, Qiming Shi, Yizhou Yang, Di Weng, Yingcai Wu (Zhejiang University)
**Difficulty** L3 · **Verdict** CORE

## Abstract

User questions often lean on domain knowledge — business logic, data conventions, analytical practice — that is neither in the schema nor stated in the question, and historical SQL query logs are where that knowledge already lives. BIRD-History is a benchmark of 1,393 tasks over 11 databases for grounding underspecified questions in historical SQL scripts. Its distinguishing feature is the annotation: each task carries ground-truth labels for *which* historical queries hold the relevant knowledge and *which SQL clauses* encode it, so retrieval effectiveness and knowledge utilization can be scored separately rather than collapsed into end-to-end accuracy. Alongside it the authors propose a plug-in retriever that extracts five types of external knowledge from historical scripts and retrieves and reranks fragments for generation, integrating into existing few-shot pipelines without prompt modification; it improves four text-to-SQL systems consistently. Dataset and code are open-sourced.

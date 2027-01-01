# PersonalAI 2.0: Enhancing knowledge graph traversal/retrieval with planning mechanism for Personalized LLM Agents

**Source** arXiv preprint · 2026-05-13 · [original](https://arxiv.org/abs/2605.13481) · Mikhail Menschikov, Matvey Iskornev, Alexander Kharitonov, Alina Bogdanova, Mikhail Belkin, Ekaterina Lisitsyna, Artyom Sosedka, Victoria Dochkina, Ruslan Kostoev, Ilia Perepechkin, Evgeny Burnaev
**Difficulty** L2 · **Verdict** CORE
- **Affiliation/funding**: **Skoltech** (Skolkovo Institute of Science and Technology) — corresponding author `m.menschikov@skoltech.ru`; funded by the **Russian Ministry of Economic Development** AI research-centre grant + Skoltech agreement №139-10-2025-033

## Abstract

This paper proposes the PersonalAI 2.0 (PAI-2) framework, which overcomes the limitations of existing GraphRAG systems — static retrieval strategies and a single search path regardless of query complexity — with a dynamic multistage query processing pipeline. Per the abstract, its "central point… is its ability to perform **adaptive, iterative information search, guided by extracted entities, matched graph vertices and generated clue-queries**." Evaluated over six benchmarks (**Natural Questions, TriviaQA, HotpotQA, 2WikiMultihopQA, MuSiQue, DiaASQ**) against **LightRAG, RAPTOR, and HippoRAG 2**. Reported: **4% average LLM-as-a-Judge gain** (⚠️ the abstract says "across four benchmarks"; §VI says "on 3 out of 6"; §VII says "on 4 out of 6"), **6%** for graph-traversal algorithms (BeamSearch, WaterCircles) over a flattened retriever (⚠️ §VI states **5%**), and **18%** for enabled search-plan enhancement over disabled, across six datasets. Separately, the memory-construction pipeline reaches **SOTA 89% information-retention on MINE-1** using **7–14B-tier** LLMs.

## Progression
- **peer** [A Knowledge Hypergraph-Based Planning and Reasoning Framework for Retrieval-Augmented Generation](../context_memory/260717_Paper_A_Knowledge_Hypergraph_Based_Planning_And_Reasoning_Framework_For_Retrieval_Augmented_Generation.md) · 260717

# RAGA: Reading-And-Graph-building-Agent for Autonomous Knowledge Graph Construction and Retrieval-Augmented Generation

**Source** arXiv preprint · 2026-05-16 · [original](https://arxiv.org/abs/2605.17072) · Chengrui Han, Zesheng Cheng
**Difficulty** L2 · **Verdict** CORE

## Abstract

Existing LLM-based knowledge graph (KG) construction is dominated by stateless batch-processing pipelines, which exhibit structural deficiencies in capturing semantic relations across chunks, entity disambiguation, and the interpretability of the construction process. These limitations undermine KG quality, retrieval accuracy, and deployment reliability in high-stakes domains. This paper proposes **RAGA (Reading And Graph-building Agent)** — an LLM-based autonomous KG construction and retrieval-fusion framework. RAGA provides an atomic toolset supporting CRUD over the full KG lifecycle, and embeds the **Read-Search-Verify-Construct** cognitive constraint into a ReAct tool loop. A KG-vector synchronization mechanism supports hybrid symbolic-vector retrieval, and evidence-anchored verification links every knowledge entry to source text to guarantee auditable provenance. **Preliminary** experiments on a subset of the QASPER scientific-QA dataset **indicate** that RAGA's fusion retrieval outperforms zero-shot baselines, with KG integration providing measurable gains in both answer and evidence quality.

⚠️ *Hedge restored. The earlier revision read "In experiments … RAGA's fusion retrieval **outperformed** the zero-shot baseline" — dropping the abstract's own "Preliminary" and "indicate", and dropping its closing sentence entirely: "**The framework design and experimental baseline serve as a reference** for agent-driven autonomous KG construction." §4.3 repeats the hedge in the authors' voice — "Given the limited evaluation sample, all results should be interpreted as preliminary" — and the conclusion calls the results "directional". This is a framework-and-baseline paper by its own account, not a results paper.*

## Progression
- **prev** [Knowledge Graph RAG: Agentic Crawling and Graph Construction in Enterprise Documents](260414_Knowledge_Graph_RAG_Agentic_Crawling_Enterprise.md) · 260414
- **peer** [KGCaRe: Explainable Complex Conditional Question Answering using Automatic Knowledge Graph Construction and Context Retrieval with LLMs](260810_Paper_KGCaRe_Explainable_Complex_Conditional_Question_Answering_With_Automatic_KG_Construction.md) · 260810

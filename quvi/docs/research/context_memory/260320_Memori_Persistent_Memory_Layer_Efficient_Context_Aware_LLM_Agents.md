# Memori: A Persistent Memory Layer for Efficient, Context-Aware LLM Agents

**Source** arXiv · 2026-03-20 · [original](https://arxiv.org/abs/2603.19935) · Luiz C. Borro, Luiz A. B. Macarini, Gordon Tindall, Michael Montero, Adam B. Struck (all Memori Labs Inc.)
**Difficulty** L2 · **Verdict** CORE
- **Code**: https://github.com/MemoriLabs/Memori

## Abstract

This paper proposes an LLM-agnostic memory layer that approaches persistent memory for autonomous LLM agents as a **data-structuring problem**. An Advanced Augmentation pipeline transforms unstructured conversation into **compact semantic triples and conversation summaries** to improve retrieval efficiency. On the LoCoMo benchmark it achieves **81.95% accuracy** while consuming only about **1,294 tokens per query** — roughly 5% of the full context. It shows **67% fewer tokens** than competing approaches (the comparison point is Zep, 1,294 vs 3,911) and **more than a 20x reduction** versus full-context (26,031 tokens). Full-context remains the accuracy ceiling at 87.52%.

## Progression
- **next** [WorldDB: A Vector Graph-of-Worlds Memory Engine with Ontology-Aware Write-Time Reconciliation](../ontology/260420_WorldDB_Vector_Graph_Of_Worlds_Memory_Engine_Ontology_Aware.md) · 260420

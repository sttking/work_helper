# The Sleeping Agent: What Gist-Based Context Compression Loses and Why

**Source** arXiv preprint · 2026-08-12 · [original](https://arxiv.org/abs/2608.11775) · Nicholas E. Kyrkewood (affiliation not listed on the arXiv abstract page)
**Difficulty** L2 · **Verdict** KEEP
- **Source access**: arXiv abstract page only (no PDF read). The four experimental conditions, the SWC salience-weighting rule, the compression ratio, the judge protocol behind "judge accuracy", and the exact wording of the prompt modification are **unverified**.

## Abstract

The paper examines **gist-based context compression** in long-horizon LLM agents through **Salience-Weighted Consolidation (SWC)**, a framework framed after sleep-based memory consolidation. It evaluates **four conditions across LoCoMo conversations** and reports a **signed, task-conditional** result: compression **excels at multi-hop reasoning and factual retrieval** but **degrades temporal question answering**. The mechanism is named: **gist abstraction preserves relational and event structure while discarding temporal information** — the summary keeps *what related to what* and loses *when*. A **targeted prompt modification** raises **temporal expression preservation from 3.05% to 62.39%** while holding performance on the other dimensions, recovering **+0.314 [0.254, 0.375] judge accuracy on category-2 (temporal) questions**.

> **Note against the curate record**: the day's curate pass, working from a truncated listing, recorded "the abstract names no benchmarks, no code release." The full abstract names **LoCoMo** as the evaluation corpus and the comments field states code and results are released. The **KEEP** verdict stands on saturation grounds (see Progression), not on evidence thinness, and the evidence base is stronger than recorded — though it remains a single-author, 7-page, single-corpus study.

## Progression
- **prev** [LightThinker++: From Reasoning Compression to Memory Management](260404_LightThinkerPP_From_Reasoning_Compression_To_Memory_Management.md) · 260404 — gist-compression origin that treats the discarded source as acceptable loss
- **prev** [MESA: Task-Adaptive Multi-Structure Evidence Selection for Long-Horizon Agent Memory](260810_Paper_MESA_Task_Adaptive_Multi_Structure_Evidence_Selection_For_Long_Horizon_Agent_Memory.md) · 260810
- **rival** [MemReread: Enhancing Agentic Long-Context Reasoning via Memory-Guided Rereading](260511_MemReread_Memory_Guided_Rereading_Agentic_Long_Context_Reasoning.md) · 260511 — recovers detail by rereading the source at query time vs. fixing the write side during consolidation
- **peer** [State Compression in Two-Agent LLM Relays: A Closed-World Study of Constraint Preservation](260520_Paper_State_Compression_In_Two_Agent_LLM_Relays_Closed_World_Study_Constraint_Preservation.md) · 260520
- **see also** [Empty shelves or lost keys? Recall is the bottleneck for parametric factuality](260812_Blog_Empty_Shelves_Or_Lost_Keys_Recall_Is_The_Bottleneck_For_Parametric_Factuality.md) · 260812

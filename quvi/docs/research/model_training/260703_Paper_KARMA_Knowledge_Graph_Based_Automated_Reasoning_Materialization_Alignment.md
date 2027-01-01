# KARMA: Knowledge graph-based Automated Reasoning Materialization and Alignment

**Source** arXiv preprint · 2026-07-03 · [original](https://arxiv.org/abs/2607.03166) · Jinkyeong Choi, Chaebin Jeong, Donghyeon Park (corresponding) — all **Sejong University, Seoul, South Korea**
**Difficulty** L3 · **Verdict** KEEP

## Abstract

Template-based contrastive data synthesis from knowledge graphs is scalable, but the candidates it produces differ only in a few entity slots while sequence-level preference optimization spreads supervision over the mostly-shared template tokens. The paper names this the **Resolution Mismatch Problem** — preference is decided by a few discriminative entity slots, but the loss is applied at whole-sequence resolution — and proposes KARMA: enumerate schema-constrained multi-hop paths over a domain KG, verbalize them into slot-aligned contrastive candidates, and train with **Slot-Parallel Alignment (SPA)**, a decoupled slot-level objective that routes preference supervision to exactly the discriminative entity slots. Across biomedical, chemistry, and computer-science benchmarks, KARMA beats base LLM and same-data SFT baselines and compares favorably with sequence- and token-level preference methods.

## Progression
- **peer** [Bounded Path Context: A Controlled Study of Visible Path History in LLM-Based Knowledge Graph Question Answering](../ontology/260526_Bounded_Path_Context_Controlled_Study_Visible_Path_History_LLM_KGQA.md) · 260526 · [Query-Aware Spreading Activation for Multi-Hop Retrieval over Knowledge Graphs](../ontology/260629_Paper_Query_Aware_Spreading_Activation_Multi_Hop_Retrieval_Knowledge_Graphs.md) · 260629

# QUMem: Personalized Memory for Query-Conditioned User-State Inference in LLM Agents

**Source** arXiv preprint · 2026-08-17 · [original](https://arxiv.org/abs/2608.16168) · Heng Wang, Yifei Li, Lingling Zhang, Pengyu Li, Xinyu Che, Xinyu Zhang, Zesheng Yang (affiliations not listed on the arXiv abstract page)
**Difficulty** L2 · **Verdict** KEEP
- **Source access**: arXiv abstract page only (no PDF read). The segmentation criterion, the three inference agents' prompts and interfaces, the typed stores' schemas, the ablations, and all benchmark numbers are reconstructed from the abstract and are **unverified**.

## Abstract

Personalization from long interaction histories fails in three specific ways, and **QUMem** is organized around fixing each. **(1) Boundaries**: fixed-turn, fixed-token or session-based segmentation either mixes unrelated dialogue or **splits an event from its causes, decisions and outcomes** — QUMem segments into **variable-length episodes by semantic continuity**. **(2) Granularity**: storing everything learned in one interaction as a single memory binds together items serving different functions — QUMem decomposes each episode into independently retrievable **factual, preference and transferable-insight** memories, preserving temporal position and source evidence. **(3) Retrieval**: treating the current task as one top-k query returns fragments that are individually relevant but fail to jointly capture **preference evolution, temporal validity and contextual applicability** — QUMem runs **three sequential agents** that identify task-specific information needs, plan multi-query retrieval over the typed stores, and **jointly infer a temporally and contextually valid user state**. It reports state-of-the-art results on **PersonaMem** and **KnowU-Bench**.

## Progression
- **prev** [Storage Is Not Memory: A Retrieval-Centered Architecture for Agent Recall](260506_Storage_Is_Not_Memory_Retrieval_Centered_Architecture_For_Agent_Recall.md) · 260506 — query-time assembly pole, with the query itself decomposed into user-state facets
- **peer** [User as Code: Executable Memory for Personalized Agents](260615_Paper_User_As_Code_Executable_Memory_Personalized_Agents.md) · 260615

# Evo-Memory: Benchmarking LLM Agent Test-Time Learning with Self-Evolving Memory

**Source** arXiv · 2025-11-25 · [original](https://arxiv.org/abs/2511.20857) · Tianxin Wei (corresponding, `twei10@illinois.edu`), Yuanchen Bei, Xuying Ning, Mengting Ai, Yunzhe Li, Jingrui He — **University of Illinois Urbana-Champaign**; Noveen Sachdeva, Benjamin Coleman, Zhankui He, Ed H. Chi, Chi Wang, Shuo Chen, Fernando Pereira, Wang-Cheng Kang, Derek Zhiyuan Cheng — **Google DeepMind**. (Wei and Yunzhe Li are marked "work done while at Google DeepMind"; the corresponding institution is UIUC, not DeepMind.)
**Difficulty** L2 · **Verdict** CORE

## Abstract

This work proposes **Evo-Memory**, a benchmark framework for systematically evaluating an LLM agent's ability to **actively self-evolve its own memory** while processing a continuous stream of tasks. Ever since [Generative Agents (230401)](230401_generative_agents.md) introduced a retrieval-, importance-, and recency-based memory architecture, the absence of a benchmark that evaluates experience reuse beyond static fact recall has been a key bottleneck. Evo-Memory focuses on **"experience reuse"**, distinct from the "conversational recall" prior research mainly addressed: not remembering the answer to a previously solved problem, but **generalizing the reasoning strategies and patterns extracted from past experience to new tasks**. The core proposed method, **ReMem**, adds an explicit memory-reasoning step to ReAct — an "**action–think–memory refine** pipeline that tightly integrates reasoning, task actions, and memory updates" (§3.3, "ReMem: Synergizing Reasoning, Acting, and Memory"). Ten-plus heterogeneous memory modules are evaluated over 10 datasets and five backbones.

⚠️ **Do not confuse ReMem's loop with Search → Synthesis → Evolve.** That triple is the benchmark's **§3.1 Problem Formulation** — a *unified abstraction under which every evaluated memory method is expressed*, "from retrieval-augmented generation to dynamic, hierarchical, and workflow-based memories, under a single iterative formulation":
- **Search**: `R_t = R(M_t, x_t)` — similarity search, index lookup, or attention over stored embeddings
- **Synthesis**: restructure `R_t` into a working context `C̃_t`; `ŷ_t = F(C̃_t)`. May be "forming a structured prompt, selecting key memory items, or merging retrieved content"
- **Evolve**: update the memory state for the next step

This shared formulation is what makes ten-plus heterogeneous memory modules comparable, and is arguably the benchmark's real contribution.

## Progression
- **prev** [Generative Agents: Interactive Simulacra of Human Behavior](230401_generative_agents.md) · 230401 — LLM-2 memory predecessor (2511 review)
- **prev** [Universal LLM Memory Does Not Exist](251121_memory_isnt_one_thing.md) · 251121
- **next** [Self-Evolving Multi-Agent Systems via Decentralized Memory](260522_Paper_Self_Evolving_Multi_Agent_Systems_Decentralized_Memory.md) · 260522
- **next** [Beyond Static Intelligence: Evaluating Continual Learning — Parth Asawa, UC Berkeley](../agent_evaluation/260812_Blog_Beyond_Static_Intelligence_Evaluating_Continual_Learning_Parth_Asawa.md) · 260812 — Opened the experience-reuse measurement question but scored on absolute accuracy — exactly what gain's stateless control is introduced to correct

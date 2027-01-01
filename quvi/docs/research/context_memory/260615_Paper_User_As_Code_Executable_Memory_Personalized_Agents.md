# User as Code: Executable Memory for Personalized Agents

**Source** arXiv preprint · 2026-06-15 · [original](https://arxiv.org/abs/2606.16707) · Bojie Li (Pine AI)
**Difficulty** L2 · **Verdict** CORE
---

## Abstract

A personalized agent needs *user memory* — a persistent model of "who the user is" that accumulates across many conversations and is referenced in every new one. Today this memory is almost always **stored** as unstructured text·knowledge graph·flat fact store and consumed via **retrieval** (fetching the items most similar to the current request). Such "bag-of-facts" memory does individual fact recall well, but because **the storing step and the acting-on-it step are separated**, it is weak at resolving contradictions·aggregating many records·enforcing rules. This paper argues that user memory should be **executable** and proposes **User as Code (UaC)** — the agent's user model becomes a *living software project* in which **typed Python objects hold the user state and ordinary Python functions encode the rules that govern that state**. Representation and reasoning happen in *one medium* that an interpreter can execute. The core mechanism is a two-phase pipeline — **periodically checkpointing into typed code an append-only log that never discards a fact**. Result: on LOCOMO recall it **ties the full-context upper bound** at 78.8% (79.8%, p=0.65) and beats every same-backbone memory baseline (next best MemMachine 72.7%, p=0.003), yet on **aggregate questions** ("how many times did I travel abroad last year?") retrieval-based memory collapses (6–43%) while UaC is nearly perfect (99%) — because the answer is *a one-line computation* over typed state, not a text search. Furthermore, because rules run deterministically on every state change, it can proactively surface **unrequested safety-critical alerts** (a new prescription drug conflicting with an allergy recorded months ago).

> Two calibrations the body forces on this framing: (a) the alerting advantage is **not** a capability retrieval lacks — live Mem0 reaches 90%/80% and the hard-set difference vs UaC is statistically inconclusive (McNemar p=0.69, n=20); the gain traces to UaC's *pre-computed constraint pipeline* (without it UaC drops to 52.5%). (b) On **LongMemEval** UaC places *third* (83.0%) behind full context and MemMachine, and is near-worst on temporal reasoning (65) — the win is domain-shaped, not general.

---

## Progression
- **peer** [Control-Plane Placement Shapes Forgetting: An Architectural Study of Agent Memory Across Thirteen System Configurations](260614_Paper_Control_Plane_Placement_Shapes_Forgetting_Architectural_Study_Agent_Memory.md) · 260614 · [DYNA : Dynamic Episodic Memory Networks for Augmenting Large Language Models with Temporal Knowledge Graphs in Continuous Learning](260614_Paper_DYNA_Dynamic_Episodic_Memory_Networks_Temporal_Knowledge_Graphs_Continuous_Learning.md) · 260614 · [QUMem: Personalized Memory for Query-Conditioned User-State Inference in LLM Agents](260817_Paper_QUMem_Personalized_Memory_For_Query_Conditioned_User_State_Inference_In_LLM_Agents.md) · 260817
- **see also** [Lessons from Studying Every Memory System — Shlok Khemani, Independent](260812_Blog_Lessons_From_Studying_Every_Memory_System_Shlok_Khemani.md) · 260812

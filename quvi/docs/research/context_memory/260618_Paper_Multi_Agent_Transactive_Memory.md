# Multi-Agent Transactive Memory

**Source** arXiv preprint · 2026-06-18 · [original](https://arxiv.org/abs/2606.19911) · To Eun Kim¹\*, Xuhong He¹\*, Dishank Jain¹\*, Ambuj Agrawal¹, Negar Arabzadeh², Fernando Diaz¹ — ¹ **Carnegie Mellon University**, ² **UC Berkeley** (\*equal contribution). NSF grant 2402874.
**Difficulty** L2 · **Verdict** KEEP
- **Code / data**: https://github.com/kimdanny/matm · trajectories released at `huggingface.co/datasets/toeunkim/matm-trajectories`

## Abstract
The trajectories (paths of reasoning, tool calls, and observations) that LLM agents produce while solving tasks are usually used once and discarded. This paper proposes a framework — **MATM (Multi-Agent Transactive Memory)** — that **stores and recalls** these trajectories **at the population level**. The core scheme is a producer / consumer split: producer agents contribute the trajectories they generate to a shared repository, and consumer agents retrieve relevant trajectories from that repository to improve their own task execution. This structure requires no coordination or joint training among agents — it is a **loosely coupled experience-sharing design pattern** that works even in a heterogeneous agent population. In interactive environments with long trajectories and rich procedural structure, such as ALFWorld and WebArena, retrieving trajectories from MATM raises downstream task performance and reduces the number of interaction steps.

## Progression
- **rival** [MemCollab: Cross-Agent Memory Collaboration via Contrastive Trajectory Distillation](260324_MemCollab_Cross_Agent_Memory_Collaboration_Contrastive_Trajectory_Distillation.md) · 260324 — raw trajectory vs contrastive distillation
- **peer** [Trace2Skill: Distill Trajectory-Local Lessons into Transferable Agent Skills](../agent_engineering/260326_Trace2Skill_Distill_Trajectory_Local_Lessons_Transferable_Agent_Skills.md) · 260326 · [ConMem: Structured Memory-Guided Adaptation in Training-Free Multi-Agent Systems](260607_Paper_ConMem_Structured_Memory_Guided_Adaptation_Training_Free_Multi_Agent_Systems.md) · 260607
- **see also** [When Does Memory Help Multi-Trajectory Inference for Tool-Use LLM Agents?](260527_When_Does_Memory_Help_Multi_Trajectory_Inference_Tool_Use_LLM_Agents.md) · 260527 · [AgentSM: Semantic Memory for Agentic Text-to-SQL](../nl2sql/260122_AgentSM_Semantic_Memory_for_Agentic_Text_to_SQL.md) · 260122

# DeferMem: Query-Time Evidence Distillation via Reinforcement Learning for Long-Term Memory QA

**Source** arXiv preprint · 2026-05-22 · [original](https://arxiv.org/abs/2605.22411) · Jianing Yin, Tan Tang (State Key Lab of CAD&CG, Zhejiang University)
**Difficulty** L3 · **Verdict** CORE

## Abstract
LLM agents still struggle with long-term memory QA — where the answer evidence is scattered across a long conversation history and buried under a large amount of irrelevant content. Existing memory systems process memory before knowing the future query and then retrieve by similarity — whether it is Mem-π-style learning of "what to write" or MemCollab-style up-front distillation, both belong to the **write-time optimization** paradigm — so the downstream answerer has to remove noise and reconstruct query-specific evidence. This paper proposes DeferMem — a long-term memory framework that decouples the problem into high-recall candidate retrieval and query-conditioned evidence distillation. DeferMem organizes the raw history with a lightweight segment-link structure and, at query time, retrieves a broad set of candidates; then a memory distiller trained with DistillPO (this paper's reinforcement learning algorithm) distills the noisy candidates into faithful · self-contained · query-conditioned evidence. DistillPO formalizes post-retrieval distillation as structured actions of message selection and evidence rewriting, and optimizes them with a decomposed-and-gated reward pipeline and structure-aligned advantage assignment — gating rewards in validity→quality order while exposing task-level correctness feedback early and assigning each reward to the responsible output span. On LoCoMo and LongMemEval-S, DeferMem simultaneously achieves the top QA accuracy, the shortest runtime, and zero commercial-API token cost for memory operations.

## Progression
- **prev** [Field-Theoretic Memory for AI Agents: Continuous Dynamics for Context Preservation](260131_Field_Theoretic_Memory_For_AI_Agents.md) · 260131
- **prev** [Dynamic Long Context Reasoning over Compressed Memory via RL](260209_Dynamic_Long_Context_Reasoning_Compressed_Memory_Via_RL.md) · 260209
- **prev** [MEMO: Memory-Augmented Model Context Optimization for Robust Multi-Turn Multi-Agent LLM Games](260309_MEMO_Memory_Augmented_Model_Context_Optimization.md) · 260309
- **prev** [MemCollab: Cross-Agent Memory Collaboration via Contrastive Trajectory Distillation](260324_MemCollab_Cross_Agent_Memory_Collaboration_Contrastive_Trajectory_Distillation.md) · 260324
- **prev** [Cognis: Context-Aware Memory for Conversational AI Agents](260327_Cognis_Context_Aware_Memory_Conversational_AI_Agents.md) · 260327
- **prev** [Escaping the Context Bottleneck: Active Context Curation for LLM Agents via Reinforcement Learning](260413_Escaping_Context_Bottleneck_Active_Context_Curation_RL.md) · 260413
- **prev** [Memanto: Typed Semantic Memory with Information-Theoretic Retrieval for Long-Horizon Agents](260423_Memanto_Typed_Semantic_Memory_Information_Theoretic_Retrieval_Long_Horizon_Agents.md) · 260423
- **prev** [Mem-π: Adaptive Memory through Learning When and What to Generate](260520_Paper_Mem_Pi_Adaptive_Memory_Learning_When_What_Generate.md) · 260520
- **next** [Just-In-Time Agent Memory with Runtime Agentic Research](260928_Paper_Just_In_Time_Agent_Memory_With_Runtime_Agentic_Research.md) · 260928 — light write-time index + RL-trained query-time distiller → agentic research over a hierarchical page-store; AOT/JIT framed as a serving-cost trade-off

# Oblivion: Self-Adaptive Agentic Memory Control through Decay-Driven Activation

**Source** arXiv preprint · 2026-03-31 · [original](https://arxiv.org/abs/2604.00131) · Ashish Rana, Chia-Chien Hung, Qumeng Sun, Julian Martin Kunkel, Carolin Lawrence
**Difficulty** L3 · **Verdict** CORE

## Abstract

Human memory adapts through selective forgetting — experiences lose accessibility over time but can be reactivated by reinforcement or contextual cues. Memory-augmented LLM agents, by contrast, rely on 'always-on' retrieval and 'flat' memory storage, so as history grows, high interference and latency arise. This paper proposes Oblivion — a memory control framework that models forgetting not as explicit deletion but as a decay-driven decrease in accessibility. Oblivion separates memory control into a read path and a write path. The read path decides when to access memory based on agent uncertainty and memory buffer sufficiency, while the write path decides what to preserve by reinforcing the memory that contributed to forming the response. This implements a hierarchical memory organization that maintains a persistent high-level strategy while dynamically loading detailed information on demand. Evaluated on static and dynamic long-horizon interaction benchmarks, Oblivion is shown to dynamically modulate memory access and reinforcement, balancing learning and forgetting under shifting context.

## Progression
- **next** [Control-Plane Placement Shapes Forgetting: An Architectural Study of Agent Memory Across Thirteen System Configurations](260614_Paper_Control_Plane_Placement_Shapes_Forgetting_Architectural_Study_Agent_Memory.md) · 260614 — From when to forget (decay) → to where mutation is judged (placement)
- **next** [Remember Your Trace: Memory-Guided Long-Horizon Agentic Framework for Consistent and Hierarchical Repository-Level Code Documentation](260514_Paper_Remember_Your_Trace_Memory_Guided_Long_Horizon_Agentic_Framework.md) · 260514
- **next** [Memory-R2: Fair Credit Assignment for Long-Horizon Memory-Augmented LLM Agents](260520_Memory_R2_Fair_Credit_Assignment_Long_Horizon_Memory_Augmented_LLM_Agents.md) · 260520

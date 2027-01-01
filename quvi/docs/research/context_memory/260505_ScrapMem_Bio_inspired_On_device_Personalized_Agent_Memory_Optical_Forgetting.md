# ScrapMem: A Bio-inspired Framework for On-device Personalized Agent Memory via Optical Forgetting

**Source** arXiv preprint · 2026-05-05 · [original](https://arxiv.org/abs/2605.03804) · Jiale Chang, Yuxiang Ren
**Difficulty** L3 · **Verdict** CORE

## Abstract

When deploying LLM agents on edge devices with personalized memory, storage limits and the accumulation of multimodal data are the core bottlenecks. This paper proposes ScrapMem, inspired by the gradual blurring of human memory. The key idea is to consolidate multimodal data into units called **Scrapbook Pages** and, via a compression technique called **Optical Forgetting**, progressively lower the clarity of old memories to reduce storage while naturally removing trivial details. An **Episodic Memory Graph** organizes key events into a temporal-causal structure. On ATM-Bench it achieves Joint@10 51.0%, up to 93% storage savings, and Recall@10 70.3%, attaining retrieval efficiency and storage efficiency simultaneously.

## Progression
- **prev** [MemGPT: Towards LLMs as Operating Systems](231012_MemGPT_Towards_LLMs_As_Operating_Systems.md) · 231012
- **prev** [From Unstructured Recall to Schema-Grounded Memory: Reliable AI Memory via Iterative, Schema-Aware Extraction](260430_Schema_Grounded_Memory_Reliable_AI_Memory_via_Iterative_Schema_Aware_Extraction.md) · 260430 — ScrapMem multimodal scrapbook+graph vs Schema-Grounded structured-record memory
- **next** [Mi-Memory: A Lifecycle Memory Framework for Personal AI](260721_Paper_Mi_Memory_A_Lifecycle_Memory_Framework_For_Personal_AI.md) · 260721

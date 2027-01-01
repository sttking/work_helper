# LightThinker++: From Reasoning Compression to Memory Management

**Source** arXiv preprint · 2026-04-04 · [original](https://arxiv.org/abs/2604.03679) · Yuqi Zhu, Jintian Zhang, Zhenjie Wan, Yujie Luo, Shuofei Qiao, Zhengke Gui, Da Zheng, Lei Liang, Huajun Chen, Ningyu Zhang (Zhejiang University, Ant Group)
**Difficulty** L3 · **Verdict** CORE

## Abstract
In LLMs, complex reasoning is constrained in efficiency by the cognitive overhead of long thought traces. This paper proposes a two-stage framework. First, **LightThinker** dynamically compresses intermediate reasoning into a gist-token-based compact semantic representation, reducing peak token usage by 70% and improving inference speed by 26%. Second, to address the irreversible information loss of static compression, it evolves into **LightThinker++**, proposing an **Explicit Adaptive Memory Management** paradigm that introduces three memory primitives — commit/expand/fold. Trained with a specialized trajectory synthesis pipeline, it simultaneously achieves a 69.9% reduction in peak tokens and a +2.42% accuracy improvement on standard reasoning, and on long-horizon agentic tasks shows a 60-70% footprint reduction and a 14.8% average performance improvement beyond 80 rounds.

## Progression
- **prev** [MemGPT: Towards LLMs as Operating Systems](231012_MemGPT_Towards_LLMs_As_Operating_Systems.md) · 231012
- **prev** [ContextEvolve: Multi-Agent Context Compression for Systems Code Optimization](260201_ContextEvolve_Multi_Agent_Context_Compression.md) · 260201
- **next** [MemReread: Enhancing Agentic Long-Context Reasoning via Memory-Guided Rereading](260511_MemReread_Memory_Guided_Rereading_Agentic_Long_Context_Reasoning.md) · 260511
- **next** [Track, Rank, Crack: Epistemic Working Memory Scales Multi-Hop Reasoning in Language Agents](260714_Paper_Track_Rank_Crack_Epistemic_Working_Memory_Scales_Multi_Hop_Reasoning.md) · 260714 — reasoning->memory compression vs epistemic-role structuring
- **next** [The Sleeping Agent: What Gist-Based Context Compression Loses and Why](260812_Paper_The_Sleeping_Agent_What_Gist_Based_Context_Compression_Loses_And_Why.md) · 260812 — gist-compression origin that treats the discarded source as acceptable loss
- **next** [Recursive Experiential-Working Memory Evolution for Long-Horizon Agent Harnesses](260825_Paper_Recursive_Experiential_Working_Memory_Evolution_For_Long_Horizon_Agent_Harnesses.md) · 260825 — Recuris makes the working-memory state the retrieval key for skill invocation, not just a compression target
- **see also** [DMF: A Deterministic Memory Framework for Conversational AI Agents](260602_Paper_DMF_Deterministic_Memory_Framework_For_Conversational_AI_Agents.md) · 260602

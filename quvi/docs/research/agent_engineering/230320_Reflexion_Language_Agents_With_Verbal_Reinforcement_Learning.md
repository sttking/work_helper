# Reflexion: Language Agents with Verbal Reinforcement Learning

**Source** 2023-03-20 · [original](https://arxiv.org/abs/2303.11366) · Noah Shinn, Federico Cassano, Edward Berman (Northeastern University), Ashwin Gopinath (MIT), Karthik Narasimhan, Shunyu Yao (Princeton University)
**Difficulty** L3 · **Verdict** CORE

## Abstract

In goal-directed scenarios where an LLM-based language agent interacts with an external environment (games, compilers, APIs, etc.), Reflexion is proposed to solve the problem of the excessive cost of traditional reinforcement learning. Reflexion is a framework that reinforces an agent through **verbal feedback** without weight updates. The agent verbally reflects on task feedback signals and stores them in an episodic memory buffer to improve decision-making in subsequent attempts. It accommodates diverse feedback types (scalar values, free-form language, etc.) and external/internal simulated feedback sources, and achieves significant performance gains over baseline agents on diverse tasks including sequential decision-making, coding, and language reasoning.

## Progression
- **next** [TRAJEVAL: Decomposing Code Agent Trajectories for Fine-Grained Diagnosis](../agent_evaluation/260325_TRAJEVAL_Decomposing_Code_Agent_Trajectories_Fine_Grained_Diagnosis.md) · 260325
- **next** [MemGPT: Towards LLMs as Operating Systems](../context_memory/231012_MemGPT_Towards_LLMs_As_Operating_Systems.md) · 231012 — MemGPT differentiates: hierarchical memory bypasses the context window Reflexion is bound by
- **rival** [Track, Rank, Crack: Epistemic Working Memory Scales Multi-Hop Reasoning in Language Agents](../context_memory/260714_Paper_Track_Rank_Crack_Epistemic_Working_Memory_Scales_Multi_Hop_Reasoning.md) · 260714 — in-episode structured state vs cross-episode verbal retry

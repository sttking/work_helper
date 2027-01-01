# MemSkill: Learning and Evolving Memory Skills for Self-Evolving Agents

**Source** arXiv · 2026-02-02 · [original](https://arxiv.org/abs/2602.02474) · Haozhen Zhang, Quanyu Long, Jianzhu Bao, Tao Feng, Weizhi Zhang, Haodong Yue, Wenya Wang
**Difficulty** L3 · **Verdict** CORE
- **Code**: https://github.com/ViktorAxelsen/MemSkill

## Abstract
Most LLM agent memory systems rely on a small set of static, hand-designed operations (extraction, consolidation, pruning). MemSkill redefines these memory operations as **learnable and evolvable memory skills**. It implements a closed-loop system in which a Controller selects relevant skills, an LLM Executor generates memory based on the skills, and a Designer analyzes hard cases to periodically evolve the skill set. It achieves consistent improvements over prior methods and strong generalization on LoCoMo, LongMemEval, HotpotQA, and ALFWorld.

## Progression
- **prev** [MemAct: Memory as Action for Autonomous Context Curation](251014_MemAct_Memory_As_Action_Autonomous_Context_Curation.md) · 251014
- **prev** [MemGPT: Towards LLMs as Operating Systems](231012_MemGPT_Towards_LLMs_As_Operating_Systems.md) · 231012 — MemSkill turns MemGPT's hand-designed page in/out operations into learnable PPO-evolved skills
- **next** [Learning to Remember: End-to-End Training of Memory Agents](260213_UMA_Learning_To_Remember_Memory_Agents.md) · 260213
- **next** [Loosely-Structured Software: Engineering Context, Structure, and Evolution Entropy in Runtime-Rewired Multi-Agent Systems](260316_Loosely_Structured_Software_Context_Engineering_Runtime_Rewired_Multi_Agent.md) · 260316
- **next** [SkillRAE: Agent Skill-Based Context Compilation for Retrieval-Augmented Execution](260511_SkillRAE_Agent_Skill_Based_Context_Compilation_Retrieval_Augmented_Execution.md) · 260511
- **next** [MemMA: Coordinating the Memory Cycle through Multi-Agent Reasoning and In-Situ Self-Evolution](260319_MemMA_Coordinating_Memory_Cycle_Multi_Agent_Reasoning.md) · 260319 — MemMA linkifies MemSkill as differentiation contrast (learned skills vs training-free plug-and-play)
- **next** [MemScope: Evolving Agent Memory Architectures through Localized Code Repair](261015_Paper_MemScope_Evolving_Agent_Memory_Architectures_Through_Localized_Code_Repair.md) · 261015 — MemSkill evolves memory skills while the executable architecture stays fixed; MemScope repairs the memory provider's code itself
- **see also** [E-mem: Multi-agent based Episodic Context Reconstruction](260129_E_Mem_Multi_Agent_Episodic_Context_Reconstruction.md) · 260129

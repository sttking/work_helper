# SkillRAE: Agent Skill-Based Context Compilation for Retrieval-Augmented Execution

**Source** arXiv preprint · 2026-05-11 · [original](https://arxiv.org/abs/2605.10114) · Xiangcheng Meng, Shu Wang, Yixiang Fang† — **The Chinese University of Hong Kong, Shenzhen** (†corresponding)
**Difficulty** L3 · **Verdict** CORE

## Abstract

For an LLM agent to perform complex tasks, it must effectively organize and leverage a skill library, but the conventional RAG-style simple prompt addition is unsuited to skill use. SkillRAE proposes a two-stage framework for **Retrieval-Augmented Execution (RAE)**: in the offline stage it constructs a **multi-level skill graph**, and in the online stage it performs retrieval and **rescue-aware compact compilation** to recover key evidence. It reports an **11.7% improvement** over the prior SOTA on SkillsBench, emphasizing the conclusion that "context compilation is crucial, instead of a mere prompt addition."

⚠️ **The 11.7% is *relative*, not percentage points.** The absolute figures are **29.26% vs 26.20%** reward mean — a **3.06-point** absolute gain (3.06 / 26.20 ≈ 11.7%). Note also the scale: even the winning method completes under a third of SkillsBench tasks.

⚠️ **Evaluation is on *two* benchmarks**, not one: **SkillsBench** (87 tasks, deterministic verifier, reward mean) and **AgentSkillOS** (30 tasks, 0–100 aggregate score). On the second, SkillRAE's margin over the native AgentSkillOS pipeline is **+1.09 points** (84.59 vs 83.50)."

## Progression
- **prev** [MCE: Meta Context Engineering via Agentic Skill Evolution](260121_MCE_Meta_Context_Engineering_Via_Agentic_Skill_Evolution.md) · 260121
- **prev** [MemSkill: Learning and Evolving Memory Skills for Self-Evolving Agents](260202_MemSkill_Learning_And_Evolving_Memory_Skills.md) · 260202
- **prev** [From Context to Skills: Can Language Models Learn from Context Skillfully?](260430_Ctx2Skill_From_Context_to_Skills_Self_Evolving_Skill_Discovery.md) · 260430
- **next** [PEEK: Context Map as an Orientation Cache for Long-Context LLM Agents](260520_Paper_PEEK_Context_Map_Orientation_Cache_Long_Context_LLM_Agents.md) · 260520

# Escaping the Context Bottleneck: Active Context Curation for LLM Agents via Reinforcement Learning

**Source** arXiv preprint · 2026-04-13 · [original](https://arxiv.org/abs/2604.11462) · Xiaozhe Li\*, Tianyi Lyu\* (equal contribution), Yizhao Yang, Liang Shan, Siyi Yang, Qingwen Liu — **Tongji University**; Ligao Zhang, Zhuoyi Huang — **CurrentsAI Research** / **Stanford University**; Yang Li — independent
**Difficulty** L3 · **Verdict** CORE

## Abstract

In long-horizon tasks, LLM reasoning performance degrades due to the **"context bottleneck"** and **"lost-in-the-middle"** phenomena caused by accumulating environmental noise. This paper proposes a **symbiotic framework that separates context management from task execution**. A lightweight specialized policy model, **ContextCurator**, is trained with reinforcement learning to actively reduce the information entropy of working memory, aggressively removing environmental noise while preserving the **reasoning anchors** (sparse data points) that are critical for future reasoning. This is combined with a frozen foundation model, **TaskExecutor**. On WebArena it raises Gemini-3.0-flash's success rate from 36.4% to 41.2% while cutting token consumption by 8.8% (47.4K -> 43.3K), and on DeepSearch it achieves a success rate of 53.9% -> 57.1% while reducing token consumption 8x. A 7B ContextCurator attains GPT-4o-level context-management performance, presenting a scalable and cost-efficient paradigm for autonomous long-horizon agents.

## Progression
- **prev** [Live-Evo: Online Evolution of Agentic Memory from Continuous Feedback](260202_Live_Evo_Online_Evolution_Of_Agentic_Memory.md) · 260202
- **prev** [Learning to Remember: End-to-End Training of Memory Agents](260213_UMA_Learning_To_Remember_Memory_Agents.md) · 260213
- **next** [From Context to Skills: Can Language Models Learn from Context Skillfully?](260430_Ctx2Skill_From_Context_to_Skills_Self_Evolving_Skill_Discovery.md) · 260430
- **next** [MemReread: Enhancing Agentic Long-Context Reasoning via Memory-Guided Rereading](260511_MemReread_Memory_Guided_Rereading_Agentic_Long_Context_Reasoning.md) · 260511
- **next** [DeferMem: Query-Time Evidence Distillation via Reinforcement Learning for Long-Term Memory QA](260522_Paper_DeferMem_Query_Time_Evidence_Distillation_RL_Long_Term_Memory_QA.md) · 260522
- **see also** [From Player to Master: Enhancing Test-Time Learning of LLM Agents via Reinforcement Learning over Memory](../model_training/260607_Paper_From_Player_To_Master_Test_Time_Learning_LLM_Agents_RL_Over_Memory.md) · 260607

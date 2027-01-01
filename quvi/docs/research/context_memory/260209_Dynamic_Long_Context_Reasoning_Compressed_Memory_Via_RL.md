# Dynamic Long Context Reasoning over Compressed Memory via End-to-End Reinforcement Learning

**Source** arXiv · 2026-02-09 · [original](https://arxiv.org/abs/2602.08382) · Zhuoen Chen, Dongfang Li, Meishan Zhang, Baotian Hu, Min Zhang (Research Institute of Computing and Intelligence, Harbin Institute of Technology, Shenzhen)
**Difficulty** L3 · **Verdict** CORE
- **System name**: **LycheeMemory** (the framework is named in the paper; this summary previously referred to it only descriptively)

## Abstract
Inspired by cognitive science, this work proposes a framework that splits long inputs into chunks, converts each into a **compressed memory representation**, and then uses a gating mechanism to selectively retrieve relevant memory blocks and process them as active working memory. The compressor and reasoning modules are jointly trained via **end-to-end reinforcement learning**, while the gating is trained as a separate classifier. The named system is **LycheeMemory**. Its stated motivation is the three-way failure of existing options — quadratic attention cost, information forgetting, and RAG's context fragmentation. On multi-hop reasoning benchmarks such as RULER-HQA, it extends context from 7K up to **1.75M tokens** (peak accuracy ~82%) while achieving **2x GPU memory reduction and 6x inference speedup** over MemAgent.

> ⚠️ Read the headline correctly: the 2x/6x figures are the paper's *summary* efficiency claim, but the per-length speedup in Table 1 is far larger at scale (up to **28.2x at 1.75M**) and near-parity at short contexts (1.0x at 7K). The efficiency win is a function of length, not a constant.

## Progression
- **prev** [Reimagining LLM Memory: Using Context as Training Data Unlocks Models That Learn at Test-Time](260109_blog_nvidia_ttt_e2e_reimagining_llm_memory.md) · 260109
- **prev** [AI Agents Need Memory Control Over More Context](260115_ACC_AI_Agents_Need_Memory_Control.md) · 260115
- **prev** [InfMem: Learning System-2 Memory Control for Long-Context Agent](260202_InfMem_Learning_System2_Memory_Control.md) · 260202
- **next** [Multi-Head Recurrent Memory Agents](260701_Paper_Multi_Head_Recurrent_Memory_Agents.md) · 260701 — compressed-memory: RL-learned compression policy vs training-free head-partitioning
- **next** [DeferMem: Query-Time Evidence Distillation via Reinforcement Learning for Long-Term Memory QA](260522_Paper_DeferMem_Query_Time_Evidence_Distillation_RL_Long_Term_Memory_QA.md) · 260522

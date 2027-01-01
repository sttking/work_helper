# ARC: Active and Reflection-driven Context Management for Long-Horizon Information Seeking Agents

**Source** arXiv · 2026-01-12 · [original](https://arxiv.org/abs/2601.12030) · Yilun Yao, Shan Huang, Elsie Dai, Zhewen Tan, Zhenyu Duan, Shousheng Jia, Yanbing Jiang, Tong Yang (Peking University, Beihang University, Qiyuan Tech)
**Difficulty** L2 · **Verdict** CORE

## Abstract
When LLM-based research agents perform long-horizon search tasks, a "context rot" phenomenon arises in which performance degrades as the interaction history grows. Existing approaches treat context as a static artifact via raw accumulation or passive summarization, so early errors or inappropriate emphasis persist. ARC is the first framework to treat context as a dynamic internal reasoning state and, through active reflection-driven monitoring and revision, to have the agent proactively reorganize its working context upon detecting misalignment or degradation. It achieves **up to** an 11% absolute accuracy improvement on BrowseComp-ZH with Qwen2.5-32B-Instruct (the authors' phrasing is "up to" — 11% is the best case, not a uniform gain).

## Progression
- **prev** [MemGPT: Towards LLMs as Operating Systems](231012_MemGPT_Towards_LLMs_As_Operating_Systems.md) · 231012
- **prev** [MemAct: Memory as Action for Autonomous Context Curation](251014_MemAct_Memory_As_Action_Autonomous_Context_Curation.md) · 251014
- **prev** [Principled Context Engineering for RAG: Statistical Guarantees via Conformal Prediction](251122_Principled_Context_Engineering_RAG_Conformal_Prediction.md) · 251122
- **prev** [AOI: Context-Aware Multi-Agent Operations via Dynamic Scheduling and Hierarchical Memory Compression](251215_AOI_Context_Aware_Multi_Agent_Operations.md) · 251215
- **next** [AI Agents Need Memory Control Over More Context](260115_ACC_AI_Agents_Need_Memory_Control.md) · 260115
- **next** [Learning to Remember: End-to-End Training of Memory Agents](260213_UMA_Learning_To_Remember_Memory_Agents.md) · 260213
- **next** [E-mem: Multi-agent based Episodic Context Reconstruction](260129_E_Mem_Multi_Agent_Episodic_Context_Reconstruction.md) · 260129 — E-mem diff-table names ARC (reflection compression) as prior; reconstruction-without-compression contrast
- **peer** [Self-Compacting Language Model Agents](260622_Paper_Self_Compacting_Language_Model_Agents.md) · 260622 · [Active Context Compression: Autonomous Memory Management in LLM Agents](260112_Focus_Active_Context_Compression.md) · 260112

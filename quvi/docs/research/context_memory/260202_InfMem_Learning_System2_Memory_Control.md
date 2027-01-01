# InfMem: Learning System-2 Memory Control for Long-Context Agent

**Source** arXiv · 2026-02-02 · [original](https://arxiv.org/abs/2602.02704) · Xinyu Wang, Mingze Li, Peng Lu, Xiao-Wen Chang, Lifeng Shang, Jinpeng Li, Fei Mi, Prasanna Parthasarathi, Yufei Cui
**Difficulty** L3 · **Verdict** CORE
- **Code**: https://github.com/UCMP13753/InfMem

## Abstract
Reasoning over ultra-long documents (32K~1M tokens) is a core challenge for LLM agents. InfMem proposes a control-focused agent that, via the **PreThink-Retrieve-Write** protocol, actively assesses evidence sufficiency within bounded memory, performs targeted document retrieval when needed, and updates memory with evidence-aware joint compression. An SFT-to-RL training pipeline calibrates the retrieval, writing, and termination decisions to task performance. On ultra-long QA benchmarks it achieves improvements over MemAgent of **+10.17** percentage points on Qwen3-1.7B, **+11.84** on Qwen3-4B, and **+8.23** on Qwen2.5-7B, while simultaneously achieving an average 3.9× (up to 5.1×) inference speedup.

## Progression
- **prev** [MemAct: Memory as Action for Autonomous Context Curation](251014_MemAct_Memory_As_Action_Autonomous_Context_Curation.md) · 251014
- **prev** [AI Agents Need Memory Control Over More Context](260115_ACC_AI_Agents_Need_Memory_Control.md) · 260115
- **prev** [MemGPT: Towards LLMs as Operating Systems](231012_MemGPT_Towards_LLMs_As_Operating_Systems.md) · 231012
- **next** [Dynamic Long Context Reasoning over Compressed Memory via RL](260209_Dynamic_Long_Context_Reasoning_Compressed_Memory_Via_RL.md) · 260209
- **next** [Neural Paging: Context Management for Turing-Complete Agents](260211_Neural_Paging_Context_Management_Turing_Complete_Agents.md) · 260211
- **next** [Diagnosing Retrieval vs. Utilization Bottlenecks in LLM Agent Memory](260302_Diagnosing_Retrieval_Vs_Utilization_Bottlenecks.md) · 260302
- **rival** [Less Context, More Accuracy: A Bi-Temporal Memory Engine for LLM Agents Where a Lean Retrieved Context Beats the Full History](260605_Paper_Less_Context_More_Accuracy_Bi_Temporal_Memory_Engine_For_LLM_Agents.md) · 260605 — RL-learned memory control vs no-learning deterministic lean-context

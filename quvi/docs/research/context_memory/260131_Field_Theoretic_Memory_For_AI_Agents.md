# Field-Theoretic Memory for AI Agents: Continuous Dynamics for Context Preservation

**Source** arXiv · 2026-01-31 · [original](https://arxiv.org/abs/2602.21220) · Subhadip Mitra (Rotalabs) — single author
**Difficulty** L4 · **Verdict** CORE
- **Code**: github.com/rotalabs/rotalabs-fieldmem

## Abstract

Existing agent memory systems store information as discrete database entries, and therefore cannot support the natural propagation of semantic associations or time-based forgetting. This paper proposes Field-Theoretic Memory (FieldMem), which models stored information as a **continuous field governed by a partial differential equation (PDE)**. Memory diffuses over a semantic space, decays differentially according to importance, and is reinforced by access events. On LongMemEval it achieves **+116%** on multi-session reasoning F1 (p<0.01, Cohen's d=3.06), **+43.8%** on temporal reasoning (p<0.001, d=9.21), and **+27.8%** on **knowledge-update retrieval recall** (p<0.001, d=5.00). In multi-agent experiments it also exhibits **over 99.8%** collective intelligence through field coupling, demonstrating that knowledge can be shared without explicit coordination between agents. The work extends the author's own prior Field-Theoretic Context System (FTCS) [Mitra, 2025].

⚠️ **Those percentages are per-category. The aggregate is within noise.** Across both benchmarks FieldMem scores **Exact Match 0.204 vs 0.198 (+3.0%)** and **F1 0.049 vs 0.048 (+2.1%)** against the vector-database baseline. The paper argues the aggregate "understates the system's advantages" by averaging over categories where field dynamics do not apply, which is a fair reading — but the headline percentages are ratios over very small absolute numbers (multi-session F1 moves 0.020 → 0.042), and a citation carrying only the category figures materially overstates the paper.

⚠️ **The paper foregrounds a different third headline in each of its own three summaries**, all of them real table values: the **abstract** says +27.8% knowledge-update retrieval recall (d = 5.00), the **introduction** says +59.1% preference recall (d = 8.96), and the **conclusion** says +38% retrieval recall on multi-session tasks. Quote whichever you use with its category attached.

## Progression
- **prev** [MemGPT: Towards LLMs as Operating Systems](231012_MemGPT_Towards_LLMs_As_Operating_Systems.md) · 231012
- **prev** [GraphRAG: From Local to Global with Graph-Based RAG](240424_GraphRAG_From_Local_To_Global.md) · 240424
- **prev** [E-mem: Multi-agent based Episodic Context Reconstruction](260129_E_Mem_Multi_Agent_Episodic_Context_Reconstruction.md) · 260129
- **next** [Live-Evo: Online Evolution of Agentic Memory from Continuous Feedback](260202_Live_Evo_Online_Evolution_Of_Agentic_Memory.md) · 260202
- **next** [Learning to Remember: End-to-End Training of Memory Agents](260213_UMA_Learning_To_Remember_Memory_Agents.md) · 260213
- **next** [DeferMem: Query-Time Evidence Distillation via Reinforcement Learning for Long-Term Memory QA](260522_Paper_DeferMem_Query_Time_Evidence_Distillation_RL_Long_Term_Memory_QA.md) · 260522

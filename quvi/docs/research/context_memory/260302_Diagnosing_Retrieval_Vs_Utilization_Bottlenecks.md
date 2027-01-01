# Diagnosing Retrieval vs. Utilization Bottlenecks in LLM Agent Memory

**Source** arXiv · 2026-03-02 · [original](https://arxiv.org/abs/2603.02473) · Boqin Yuan (UC San Diego), Yue Su (Carnegie Mellon University), Kun Yao (University of North Carolina)
**Difficulty** L2 · **Verdict** CORE

## Abstract

Presents a framework that systematically and separately diagnoses whether performance differences in memory-augmented LLM agents stem from the **information storage method (write strategy)** or the **retrieval method**. Running a 3×3 factorial study of 3 write strategies × 3 retrieval methods on the LoCoMo benchmark, it finds that the **retrieval method dominates performance** (20-point accuracy difference) while the write strategy's impact is marginal (3-8 points). In particular, Basic RAG — which stores the original text verbatim with no LLM calls — performs equal to or better than costly fact extraction or summarization. Most failures occur at the retrieval stage, while utilization failures and hallucinations are consistently low regardless of configuration.

## Progression
- **prev** [MemGPT: Towards LLMs as Operating Systems](231012_MemGPT_Towards_LLMs_As_Operating_Systems.md) · 231012
- **prev** [InfMem: Learning System-2 Memory Control for Long-Context Agent](260202_InfMem_Learning_System2_Memory_Control.md) · 260202
- **prev** [Live-Evo: Online Evolution of Agentic Memory from Continuous Feedback](260202_Live_Evo_Online_Evolution_Of_Agentic_Memory.md) · 260202
- **prev** [Learning to Remember: End-to-End Training of Memory Agents](260213_UMA_Learning_To_Remember_Memory_Agents.md) · 260213
- **next** [From Raw Interaction to Reusable Knowledge: Rethinking Memory for AI Agents](260310_blog_microsoft_research_plugmem_rethinking_memory.md) · 260310

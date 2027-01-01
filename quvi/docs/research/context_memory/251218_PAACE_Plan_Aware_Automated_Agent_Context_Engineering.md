# PAACE: A Plan-Aware Automated Agent Context Engineering Framework

**Source** arXiv · 2025-12-18 · [original](https://arxiv.org/abs/2512.16970) · Kamer Ali Yuksel
**Difficulty** L3 · **Verdict** CORE

## Abstract
When an LLM agent handles a complex multi-step workflow, performance degrades as the context expands rapidly.
**Where [AOI(251215)](251215_AOI_Context_Aware_Multi_Agent_Operations.md) performed compression relative to the current state via an LLM Context Compressor + 3-layer memory, this paper makes compression plan-aware: a teacher LLM looks ahead at the next k task steps and compresses (PAACE-Syn), then a distilled compressor (PAACE-FT) cuts cost — context ↓35-60% across 3 benchmarks, with FT retaining 97% of teacher performance at a 10×+ reduction in inference cost.**
PAACE is a unified framework that performs **plan-aware context compression**, composed of PAACE-Syn, in which a teacher LLM performs compression that considers the next k task steps, and PAACE-FT, a distilled compressor that imitates successful compression to drastically reduce inference cost. It is trained on 1.2M synthetic workflows (9.5B tokens), improving agent accuracy while cutting context by 35-60% across the three benchmarks AppWorld, OfficeBench, and 8-Objective QA. The distilled PAACE-FT retains 97% of teacher performance while reducing inference cost by more than 10×.

## Progression
- **prev** [MemGPT: Towards LLMs as Operating Systems](231012_MemGPT_Towards_LLMs_As_Operating_Systems.md) · 231012
- **prev** [Compressive Transformers for Long-Range Sequence Modelling](191113_Compressive_Transformers_Long_Range_Sequence_Modelling.md) · 191113
- **prev** [Principled Context Engineering for RAG: Statistical Guarantees via Conformal Prediction](251122_Principled_Context_Engineering_RAG_Conformal_Prediction.md) · 251122
- **prev** [AOI: Context-Aware Multi-Agent Operations via Dynamic Scheduling and Hierarchical Memory Compression](251215_AOI_Context_Aware_Multi_Agent_Operations.md) · 251215
- **next** [Active Context Compression: Autonomous Memory Management in LLM Agents](260112_Focus_Active_Context_Compression.md) · 260112
- **next** [AI Agents Need Memory Control Over More Context](260115_ACC_AI_Agents_Need_Memory_Control.md) · 260115
- **next** [SPL: Structured Prompt Language for Declarative Context Management](260223_SPL_Structured_Prompt_Language_Declarative_Context_Management.md) · 260223

# Beyond the Context Window: A Cost-Performance Analysis of Fact-Based Memory vs. Long-Context LLMs for Persistent Agents

**Source** arXiv · 2026-03-05 · [original](https://arxiv.org/abs/2603.04814) · Natchanon Pollertlam, Witchayut Kornsuwannawit (**Bricks Technology**)
**Difficulty** L2 · **Verdict** CORE

## Abstract

A persistent conversational AI system must choose between passing the entire conversation history to a long-context LLM and a dedicated memory system that extracts and retrieves structured facts. This paper compares a **Mem0 framework-based fact-based memory system** and **long-context LLM inference** across three memory-centric benchmarks (LongMemEval, LoCoMo, PersonaMemv2) along two axes: accuracy and cumulative API cost. It develops a cost model that accounts for prompt caching and derives the break-even point at which the memory system becomes economically favorable — **after roughly 10 interactions at a 100k-token context length**, with the break-even falling as context grows.

⚠️ **The accuracy half of the finding is lopsided, not a tie.** Long-context GPT-5-mini "achieves higher factual recall on LongMemEval and LoCoMo" — **by 33.4 and 35.2 percentage points** — and the memory system is competitive *only* on PersonaMem v2, "where persona consistency depends on stable, factual attributes suited to flat-typed extraction." The paper's actual thesis is therefore an explicit accuracy-for-cost trade, not a wash: memory loses materially on recall and wins on cumulative spend past ~10 turns.

## Progression
- **prev** [MemGPT: Towards LLMs as Operating Systems](231012_MemGPT_Towards_LLMs_As_Operating_Systems.md) · 231012 — Beyond linkifies MemGPT as differentiation contrast (architecture w/o cost analysis vs dual-axis)
- **next** [From Raw Interaction to Reusable Knowledge: Rethinking Memory for AI Agents](260310_blog_microsoft_research_plugmem_rethinking_memory.md) · 260310
- **peer** [Token Optimization and Context Window Management in Multi-Agent AI Workflows](260817_Paper_Token_Optimization_And_Context_Window_Management_In_Multi_Agent_AI_Workflows.md) · 260817

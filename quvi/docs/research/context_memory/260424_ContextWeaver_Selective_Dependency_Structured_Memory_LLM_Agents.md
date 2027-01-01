# ContextWeaver: Selective and Dependency-Structured Memory Construction for LLM Agents

**Source** arXiv preprint · 2026-04-24 · [original](https://arxiv.org/abs/2604.23069) · Yating Wu (UT Austin, intern), Yuhao Zhang, Sayan Ghosh, Sourya Basu, Anoop Deoras, Jun Huan, Gaurav Gupta — **AWS AI Labs**
**Difficulty** L3 · **Verdict** CORE

## Abstract

**Following the thread where [MemMA(260319)](260319_MemMA_Coordinating_Memory_Cycle_Multi_Agent_Reasoning.md) introduced the reasoning graph as a memory primitive, this paper complements the sliding-window limitation of the SWE-Bench Verified setting with selective dependency-structured memory.**

In long-context interaction, LLM agents suffer from context management such as sliding windows or prompt compression dropping dependency information needed by later steps. Existing retrieval-based memory also misses the causal/logical structure required for multi-step reasoning. ContextWeaver is a dependency-structured memory framework that organizes an agent's interaction trace into a graph of reasoning steps and selectively picks the context needed for future actions. It provides (1) dependency-based graph construction and traversal, (2) dependency summarization that compresses the root-to-step reasoning path, and (3) a lightweight validation layer that reflects execution feedback. On SWE-Bench Verified and Lite it reports pass@1 improvements and reduced reasoning-step and token usage versus the sliding-window baseline.

The paper defines its two key words in a footnote: **"causal"** = dependencies created by *tool outputs* (e.g. test results that trigger follow-up edits); **"logical"** = dependencies created by *reasoning steps* that reuse, refine, or resolve earlier hypotheses.

⚠️ **The headline is conditional, and the paper's own summary says so**: "ContextWeaver performs best **when dependency structure is constructed with sufficient quality**." In the unified setting it wins with Claude Sonnet 4 but **loses to the plain sliding window with GPT-5 (both splits) and on Gemini 3 Flash Verified** — 3 wins and 3 losses across six model×split cells. It wins cleanly only when a strong model builds the graph.

## Progression
- **prev** [MemMA: Coordinating the Memory Cycle through Multi-Agent Reasoning and In-Situ Self-Evolution](260319_MemMA_Coordinating_Memory_Cycle_Multi_Agent_Reasoning.md) · 260319

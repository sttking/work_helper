# Contextual Agentic Memory is a Memo, Not True Memory

**Source** arXiv preprint · 2026-04-30 · [original](https://arxiv.org/abs/2604.27707) · Binyan Xu\*, Kehuan Zhang (**The Chinese University of Hong Kong**); Xilin Dai\* (**Zhejiang University**) — \*equal contribution
**Difficulty** L2 · **Verdict** CORE

## Abstract

This paper argues that current agent memory systems — vector stores, retrieval-augmented generation, scratchpads, context management — actually only perform lookup operations and are not true memory. **As the next step in the LLM-2 progression where 「Memory Isn't One Thing」(251121) presented a memory taxonomy with its "no general-purpose LLM memory" thesis, this paper goes one step further and formalizes, via Complementary Learning Systems theory, that vector store, RAG, scratchpad, and context window are all merely memos that lack weight-based consolidation.** This distinction has important consequences for agent capability, long-term learning, and security. The authors distinguish retrieval (which generalizes by similarity to stored examples) from weight-based memory (which applies an abstract principle to novel inputs), and draw on neuroscience's Complementary Learning Systems theory to point out that the coupling of fast hippocampal storage and slow neocortical consolidation is absent in current AI agents. They propose a framework in which the two kinds of memory coexist.

⚠️ **This is a position paper with *formal results*, not a purely conceptual one.** The abstract's operative phrase is "a category error **with provable consequences**," and the body delivers: **Theorem 1 (Compositional Sample Complexity Separation)** with a full proof and a constructive modular-arithmetic example, plus a Performance Ceiling Bound and an information-theoretic bound on ICL accuracy via **Fano's inequality**, across five appendices. Characterizing it as "conceptual framework and critical analysis" understates what it argues.

**The paper is also careful not to say retrieval was a mistake**, which the summary above flattens: "The pivot to retrieval was not irrational: external stores are **reversible, auditable, and safe to deploy** — genuinely valuable properties under production constraints. Our argument is not that retrieval was the wrong choice to ship; **it was the right choice to ship**. But the field has since conflated 'best engineering compromise available' with 'sufficient substitute for learning'." The target is the conflation, not the technique.

## Progression
- **prev** [The Root Theorem of Context Engineering](260329_Root_Theorem_Of_Context_Engineering.md) · 260329
- **prev** [Multi-Layered Memory Architectures for LLM Agents: An Experimental Evaluation of Long-Term Context Retention](260331_Multi_Layered_Memory_Architectures_LLM_Agents.md) · 260331
- **prev** [ByteRover: Agent-Native Memory Through LLM-Curated Hierarchical Context](260402_ByteRover_Agent_Native_Memory_LLM_Curated_Hierarchical_Context.md) · 260402
- **prev** [Engram: Memory by Weaviate](260421_blog_weaviate_engram_deep_dive_memory_architecture.md) · 260421
- **next** [MEMTIER: Tiered Memory Architecture and Retrieval Bottleneck Analysis for Long-Running Autonomous AI Agents](260505_MEMTIER_Tiered_Memory_Architecture_Retrieval_Bottleneck_Long_Running_Agents.md) · 260505
- **rival** [Memory is Reconstructed, Not Retrieved: Graph Memory for LLM Agents](260605_Paper_Memory_Is_Reconstructed_Not_Retrieved_Graph_Memory_LLM_Agents.md) · 260605 — Memory is not lookup (a memo vs true memory)

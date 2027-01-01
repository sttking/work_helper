# Developing Adaptive Context Compression Techniques for Large Language Models in Long-Running Interactions

**Source** arXiv · 2026-03-31 · [original](https://arxiv.org/abs/2603.29193) · Payal Fofadiya, Sunil Tiwari
**Difficulty** L2 · **Verdict** CORE

## Abstract

The paper proposes a framework that addresses the performance degradation arising in long-running LLM conversations.
**Where [Density-aware (260326)](260326_Density_Aware_Soft_Context_Compression_Semi_Dynamic_Ratio.md) remained at a single Discrete Ratio Selector that differentiates the compression ratio by information density, this paper combines three axes — importance-aware selection + coherence-sensitive filtering + dynamic budget — to extend it while preserving the logical chain, achieving improved answer quality, retrieval accuracy, and coherence on LOCOMO·LOCCO·LongBench together with simultaneous reductions in token and latency.**
By combining three techniques — **importance-aware memory selection, coherence-sensitive filtering, dynamic budget allocation** — it manages context expansion while preserving key conversational elements. On the LOCOMO, LOCCO, and LongBench benchmarks it achieves improvements in answer quality, retrieval accuracy, and coherence while reducing token consumption and processing latency.

---

⚠️ **Read this one for its framing, not its evidence.** The three-axis decomposition is a useful way to think about compression policy, and that is what the collection should take from it. The empirical support is weak in ways that are worth stating precisely, because the abstract's language ("consistent improvements… substantial token reduction") does not signal them:

- **Every "Ours" figure is a range, not a measurement.** Answer accuracy 0.89–0.91, retrieval 0.94–0.95, recall 0.68–0.71, coherence 0.95–0.96, token reduction 25–55%, latency 10–35%. No definition of what the ranges span — no seeds, no n, no confidence intervals, no standard deviations. The words "seed," "confidence interval" and "std" appear **zero** times in the paper.
- **The baselines were not run.** Table I is explicitly "using baseline values **reported in prior studies**," and Table II compares "quantitative results reported in prior studies" across *different datasets and setups*. There is no controlled comparison anywhere — the method's ranges are placed beside numbers lifted from other papers.
- **The margins are inside the noise the ranges imply.** Against ILSTMA: answer 0.884 → 0.89–0.91, retrieval 0.938 → 0.94–0.95, recall 0.663 → 0.68–0.71, coherence 0.948 → 0.95–0.96. The paper's own figure caption calls this "**slightly** improved performance," and Table IV's text likewise says "**slightly** improved stability."
- **No model is ever named.** The entire experimental setup is: "conducted on Google Colab using paid GPU resources." No LLM, no parameter count, no hyperparameters, no prompt.
- **There is no ablation.** The claim that the three techniques are complementary is asserted, never tested — no variant removes one axis.
- Subject class is **cs.CV**, which does not match the content, and reference [3] — cited for latency — is a **2014 survey of internet latency**, not an LLM result.

## Progression
- **prev** [Density-aware Soft Context Compression with Semi-Dynamic Compression Ratio](260326_Density_Aware_Soft_Context_Compression_Semi_Dynamic_Ratio.md) · 260326
- **prev** [Active Context Compression: Autonomous Memory Management in LLM Agents](260112_Focus_Active_Context_Compression.md) · 260112
- **prev** [ContextEvolve: Multi-Agent Context Compression for Systems Code Optimization](260201_ContextEvolve_Multi_Agent_Context_Compression.md) · 260201
- **next** [Decision-Aware Memory Cards: Counterfactual-Inspired Context Selection and Compression for Tool-Using LLM Agents](260606_Paper_Decision_Aware_Memory_Cards_Counterfactual_Inspired_Context_Selection_Compression.md) · 260606 — CE-11 lineage: adaptive compression ratio → decision-aware counterfactual selection
- **next** [The Compaction Cliff in Long-Running AI Agent Memory](260824_Paper_The_Compaction_Cliff_In_Long_Running_AI_Agent_Memory.md) · 260824 — adaptive compression schedule vs. typed retention policy
- **peer** [Tool-Schema Compression Enables Agentic RAG Under Constrained Context Budgets](260524_Paper_Tool_Schema_Compression_Enables_Agentic_RAG_Under_Constrained_Context_Budgets.md) · 260524 · [Less Context, Better Agents: Efficient Context Engineering for Long-Horizon Tool-Using LLM Agents](260608_Paper_Less_Context_Better_Agents_Efficient_Context_Engineering_Long_Horizon_Tool_Using_LLM_Agents.md) · 260608 · [Retain or Consolidate? Budget-Dependent Operator Selection for Language Agent Memory](260720_Paper_Retain_Or_Consolidate_Budget_Dependent_Operator_Selection_Language_Agent_Memory.md) · 260720 · [SALT: Salience-Aware Lexical Trie for Long-Context Compression](260720_Paper_SALT_Salience_Aware_Lexical_Trie_For_Long_Context_Compression.md) · 260720

# Density-aware Soft Context Compression with Semi-Dynamic Compression Ratio

**Source** arXiv · 2026-03-26 · [original](https://arxiv.org/abs/2603.25926) · Yijiong Yu, Huazheng Wang (**Oregon State University**); Shuai Yuan, Jie Zheng, Ji Pei (**DeepSolution**). Code, data and model weights released on GitHub.
**Difficulty** L2 · **Verdict** CORE

## Abstract

Addresses the problem that existing soft context compression **ignores differences in the information density of natural language and applies a uniform compression ratio**. It proposes the **Semi-Dynamic Context Compression** framework, whose core is the **Discrete Ratio Selector** — it predicts a compression target based on intrinsic information density and quantizes it to a predefined set of discrete compression ratios. It is jointly trained on synthetic data (with summary length as the label), and shows that the density-aware framework **consistently outperforms the static baseline** on a mean-pooling backbone, "establishing a robust Pareto frontier for context compression techniques."

⚠️ **This is *soft* compression — the output is latent vectors, not shorter text.** The context is encoded into a smaller number of **latent tokens** that replace the original token embeddings at the decoder. A classic soft-compression pipeline is **encoder** (initialized from an LLM) → **converter** (a two-layer MLP aligning dimensionality) → **decoder** (same LLM, consuming compressed features as token embeddings). Nothing human-readable comes out, which materially constrains how the idea transfers.

**The paper's real contribution is a negative result about *why* fully-dynamic compression fails**, not the density idea itself — see "The Pitfall" below. The abstract states it plainly: "models struggle intrinsically with operations parameterized by input dependent, **continuous structural hyperparameters**."

## Progression
- **next** [Developing Adaptive Context Compression Techniques for Large Language Models in Long-Running Interactions](260331_Developing_Adaptive_Context_Compression_LLMs_Long_Running_Interactions.md) · 260331
- **next** [The Compaction Cliff in Long-Running AI Agent Memory](260824_Paper_The_Compaction_Cliff_In_Long_Running_AI_Agent_Memory.md) · 260824 — CE-11 differentiates compression ratio by density; this by verbatim-enforceability
- **rival** [Decision-Aware Memory Cards: Counterfactual-Inspired Context Selection and Compression for Tool-Using LLM Agents](260606_Paper_Decision_Aware_Memory_Cards_Counterfactual_Inspired_Context_Selection_Compression.md) · 260606 — Differentiating the compression ratio (density) vs selection by contribution to the decision — contrasting axes within the same compression cluster
- **peer** [Less Context, Better Agents: Efficient Context Engineering for Long-Horizon Tool-Using LLM Agents](260608_Paper_Less_Context_Better_Agents_Efficient_Context_Engineering_Long_Horizon_Tool_Using_LLM_Agents.md) · 260608 · [Retain or Consolidate? Budget-Dependent Operator Selection for Language Agent Memory](260720_Paper_Retain_Or_Consolidate_Budget_Dependent_Operator_Selection_Language_Agent_Memory.md) · 260720 · [SALT: Salience-Aware Lexical Trie for Long-Context Compression](260720_Paper_SALT_Salience_Aware_Lexical_Trie_For_Long_Context_Compression.md) · 260720

# GraphRAG: Improving global search via dynamic community selection

**Source** Microsoft Research · 2024-11-15 · [original](https://www.microsoft.com/en-us/research/blog/graphrag-improving-global-search-via-dynamic-community-selection/) · Bryan Li, Ha Trinh, Darren Edge, Jonathan Larson (Microsoft Research)
**Difficulty** L3 · **Verdict** CORE

## Summary
- Microsoft Research replaces GraphRAG global search's pre-fixed hierarchy level with dynamic community selection, having the LLM rate each report from the root and pruning irrelevant subtrees.
- Only the surviving reports enter map-reduce, which cuts token cost by 77% against static level 1 while answer quality stays at parity.
- Exploring deeper reverses the cost sign and reports significant quality gains, but that half of the result rests on a favourably selected question subset.

## Progression
This post solves the static-level-selection problem of community-hierarchy-based global search with dynamic community selection and a cost-tiered model strategy (GPT-4o-mini rating + GPT-4o summarization), achieving a 77% token-cost reduction.

- **prev** [GraphRAG: From Local to Global with Graph-Based RAG](../context_memory/240424_GraphRAG_From_Local_To_Global.md) · 240424
- **see also** [EpisTwin: KG-Grounded Neuro-Symbolic Personal AI](260306_EpisTwin_KG_Grounded_Neuro_Symbolic_Personal_AI.md) · 260306

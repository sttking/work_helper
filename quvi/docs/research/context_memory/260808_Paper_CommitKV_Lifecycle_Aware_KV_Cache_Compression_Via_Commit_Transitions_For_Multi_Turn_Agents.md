# CommitKV: Lifecycle-Aware KV Cache Compression via Commit Transitions for Multi-Turn Agents

**Source** arXiv preprint · 2026-08-08 · [original](https://arxiv.org/abs/2608.07855) · Weizhong Huang, Jinchao Zhang, Xiawu Zheng (affiliations not listed on the arXiv abstract page)
**Difficulty** L2 · **Verdict** KEEP
- **Source access**: arXiv abstract page only (no PDF read). The token-page granularity, the deletion-effect measurement, the greedy joint test's bound, the protection-set sizing, and all benchmark magnitudes are reconstructed from the abstract and are **unverified**.

## Abstract

Multi-turn **ReAct** agents accumulate growing trajectories of reasoning, tool calls, and observations, so their KV caches grow with them. Existing compression evicts states with **low attention scores**, but low attention *in the current turn* does not imply future irrelevance — temporarily inactive information may matter later, and snapshot-based eviction cannot distinguish **temporarily dormant** information from information that has **completed its role**. **CommitKV** identifies KV lifecycles through **commit transitions**. It divides completed agent events into **token pages** and compares each eligible page's **deletion effect before a tool-call commit** against the effect **after the commit's returned observation has been incorporated**. From these paired measurements it separates dormant pages from **high-to-low completion candidates**. A **greedy joint test** accepts candidates for retirement only when their **combined post-commit effect remains bounded**. At a later compression checkpoint, accepted pages are excluded, a bounded set of pages awaiting post-commit measurement is protected, and the remainder is retained within the cache budget using the **same token indices for keys, values, and absolute positions**. Experiments report reduced agent memory use, faster end-to-end inference, and higher accuracy than existing KV compression methods.

## Progression
- **rival** [Cache Engineering for Agents](261020_Paper_Cache_Engineering_For_Agents.md) · 261020 — both remove dead agent KV states without re-prefill; CommitKV evicts server-side at commit transitions, here the agent issues drop/repos and the engine handles history-dependent cache state
- **peer** [Learning how to Forget: Fine-tuning for Long-Context Sparse Attention](260820_Paper_Learning_How_To_Forget_Fine_Tuning_For_Long_Context_Sparse_Attention.md) · 260820
- **see also** [Parser States Already Know: Structure-Conditioned KV Persistence for Structured Generation](260828_Paper_Parser_States_Already_Know_Structure_Conditioned_KV_Persistence_For_Structured_Generation.md) · 260828

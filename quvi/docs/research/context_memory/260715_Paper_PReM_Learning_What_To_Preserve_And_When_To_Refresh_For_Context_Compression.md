# PReM: Learning What to Preserve and When to Refresh for Context Compression

**Source** arXiv preprint · 2026-07-15 · [original](https://arxiv.org/abs/2607.14327) · Bohan Yu, Lei Shen, Chenxi Zhou, Chen Han, Junlin Liu, Wenbo Su, Yu Cheng, Bo Zheng (affiliations not listed on the arXiv abstract page)
**Difficulty** L3 · **Verdict** KEEP

## Abstract
Efficient long-context inference is not only about reducing memory cost but about **keeping useful contextual evidence accessible as generation proceeds**. Existing compression approaches — KV-cache compression and context compression alike — either make an **early, irreversible decision** about what to keep or delegate to an **external compressor**, which makes it hard to adapt the compressed context to evidence needed by *later* reasoning steps. **PReM (Preserve and Refresh Memory)** keeps the long context as the model's **internal layer-wise KV memory** and learns both *what to preserve* and *when to refresh* it: a dedicated **memory layer** makes selection decisions, and a special **memory token `<m>`** triggers a refresh during generation. Training uses **Phase-Separated Refresh Training**, aligning memory selection with memory-conditioned generation while preserving continuity across refreshes. At **32K-token contexts** PReM outperforms strong baselines under both **16× and 32× compression** while maintaining a favorable answer-quality/inference-efficiency balance. **In the collection this attaches to [CE-11](AGENTS.md) (adaptive compression ratio) and [CE-5](AGENTS.md) (compression·learning), with a cross-edge to the OS-paging branch since preserve+refresh ≈ learned evict + page-in.**

## Progression
- **next** [Retain or Consolidate? Budget-Dependent Operator Selection for Language Agent Memory](260720_Paper_Retain_Or_Consolidate_Budget_Dependent_Operator_Selection_Language_Agent_Memory.md) · 260720 — makes the compression decision revisable during generation rather than committed pre-generation
- **next** [MemTools: A Unified Research Framework for Interoperable Agent Memory](260723_Paper_MemTools_Unified_Research_Framework_For_Interoperable_Agent_Memory.md) · 260723

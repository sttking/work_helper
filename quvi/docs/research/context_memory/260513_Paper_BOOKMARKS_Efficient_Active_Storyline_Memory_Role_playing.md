# BOOKMARKS: Efficient Active Storyline Memory for Role-playing

**Source** arXiv preprint · 2026-05-13 · [original](https://arxiv.org/abs/2605.14169) · Letian Peng, Ziche Liu, Yiming Huang, Longfei Yun, Kun Zhou, Yupeng Hou, Jingbo Shang — **University of California, San Diego**
**Difficulty** L2 · **Verdict** CORE

## Abstract

Role-playing agents handle long storylines and must maintain character consistency, but existing memory approaches (especially recurrent summarization) lose important details during compression. This paper proposes **BOOKMARKS** — a search-based storyline memory framework. The core is maintaining task-relevant **bookmarks** — a question, its answer, and the **story point at which that answer is valid**. Two mechanisms are combined: (1) **active grounding** — proposing task-specific questions per prediction, (2) **passive updating** — synchronizing only the selected bookmarks, and only over the unseen suffix. ⚠️ The three search types are **`concept`, `behavior`, and `state`**, each with its own synchronization operator. It outperforms RPA memory baselines across 85 characters from 16 artifacts.

The motivating analogy is explicit: naive search-based grounding "incurs high computational cost because every query must read the storyline from the beginning to ensure lossless search", whereas "avid human readers … do not revisit the whole book for certain information, but instead leave bookmarks as information-checking points" (e.g. *"the protagonist's location in Chapter 4"*). Bookmarks is that reading strategy mechanized — the point is not a better retrieval unit but **amortizing lossless search over repeated queries**.

## Progression
- **prev** [MEMO: Memory-Augmented Model Context Optimization for Robust Multi-Turn Multi-Agent LLM Games](260309_MEMO_Memory_Augmented_Model_Context_Optimization.md) · 260309
- **prev** [PREPING: Building Agent Memory without Tasks](260511_Paper_PREPING_Building_Agent_Memory_Without_Tasks.md) · 260511

# Text-to-SQL as Dual-State Reasoning: Integrating Adaptive Context and Progressive Generation

**Source** arXiv · 2025-11-26 · [original](https://arxiv.org/abs/2511.21402) · Qibin Song, Boyan Xu (Guangdong University of Technology), Zhifeng Hao (Guangdong University of Technology; Shantou University), Ruichu Cai (Guangdong University of Technology; Peng Cheng Laboratory)
**Difficulty** L2 · **Verdict** CORE
> ✅ **All 21 numeric claims verified**, including every ablation delta, the recall/token/call figures, the error-analysis shares, and the BIRD per-difficulty row — each correctly attributed. The `+6.03%` framing is verbatim, *"a 6.03% absolute improvement over ReFORCE, which relies on an 8-path voting mechanism."*
>
> ⚠️ **Author order differs from arXiv metadata**, which lists **Zhifeng Hao, Qibin Song, Ruichu Cai, Boyan Xu**.
>
> ⚠️ **"SOTA" is the document's word, not the paper's** — the abstract claims *"competitive performance"*. DSR-SQL is the top row of its own comparison table, but the authors do not assert state-of-the-art.

## Abstract

Existing Text-to-SQL systems struggle with context capacity, schema linking, and understanding DB semantics on large databases. **DSR-SQL** reframes Text-to-SQL as a reasoning problem over two interacting states: (1) an **adaptive context state** that manages database visibility, and (2) a **progressive generation state** that progressively evolves the SQL through execution feedback. Through the interaction of these two states, it integrates schema compression, adaptive selection, semantic alignment, and feedback-based generation, achieving **35.28%** execution accuracy on Spider 2.0-Snow and **68.32%** on BIRD dev without post-training or in-context examples.

## Progression
- **prev** [Alpha-SQL: Zero-Shot Text-to-SQL using Monte Carlo Tree Search](250224_Alpha_SQL_Zero_Shot_Text_to_SQL_Using_MCTS.md) · 250224 — Dual-State differentiation row: Alpha-SQL searches for SQL in a fixed context vs a Context State that adaptively composes the context itself - feedback-based evolution rather than search

# BalanceRAG: Joint Risk Calibration for Cascaded Retrieval-Augmented Generation

**Source** arXiv preprint · 2026-05-20 · [original](https://arxiv.org/abs/2605.20084) · Zijun Jia, Yuanchang Ye, Sen Jia, Yiyao Qian, Haoning Wang, Baojie Chen, Diyin Tang, Jinsong Yu\*, Zhiyuan Wang\* — Beihang University · Shenzhen Institute of Advanced Technology · Zhejiang University of Finance & Economics · University of Electronic Science and Technology of China
**Difficulty** L3 · **Verdict** CORE

## Abstract
Applying RAG indiscriminately to every query wastes retrieval resources even when the model can produce a reliable answer on its own. BalanceRAG is a **training-free** calibration method for a **two-branch cascade** — attempt an answer LLM-only, escalate to a RAG fallback if uncertain, abstain if neither branch is trustworthy. Its stated motivation is that calibrating such a cascade **stage by stage is conservative**, because the final utility depends on the *joint* thresholding of both branches. The key technique is treating the threshold pair as an "operating point on a two-dimensional lattice" and certifying safe points via **sequential graphical testing (SGT)**, which controls family-wise error at level δ while recycling significance budget along the lattice — strictly less conservative than Bonferroni on a dense grid. Experiments cover **three open-domain QA benchmarks (TriviaQA, SQuAD v2, NQ) and eight backbones across four families** (Qwen2.5, Qwen3, Llama3, Vicuna).

The doc previously omitted the abstract's second contribution: BalanceRAG **also extends to multi-risk calibration**, bounding *retrieval usage* jointly with the selection-conditioned answer risk — a second target α₂ on the fallback invocation rate, combined per-node by the intersection–union rule.

## Progression
- **prev** [Introducing Contextual Retrieval](240919_Blog_introducing_contextual_retrieval_anthropic.md) · 240919

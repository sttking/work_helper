# LIMIT: Less Is More for Instruction Tuning in Text-to-SQL

**Source** arXiv preprint · 2026-09-21 · [original](https://arxiv.org/abs/2609.24186) · Haoyuan Ma, Hengwei Liu, Linjuan Wu, Yongliang Shen, Weiming Lu
**Difficulty** L2 · **Verdict** KEEP
**Source access** arXiv abstract page only; the four-stage selection pipeline and its ablations are in the PDF and unread here.

## Abstract

Reasoning-enhanced fine-tuning for text-to-SQL has been built on the assumption that scale drives performance, so the working recipe is a massive instruction corpus. LIMIT asks the opposite question — what is the *minimal* data requirement for effective text-to-SQL instruction tuning — and answers it with a data-centric selection framework rather than a new model or decoding scheme. Four stages compose it: **difficulty-aware filtering** that keeps only samples inside the model's learning frontier, **chain-of-thought synthesis with consistency-based selection**, **multi-dimensional quality scoring via LLM-as-judge**, and a **genetic algorithm** that jointly maximizes schema coverage and sample quality over the surviving pool. The selected sets are very small: **796 samples on BIRD and 863 on Spider, at 100% table coverage**, and training Qwen3-8B on them reaches **69.1% and 88.9% execution accuracy** — reported as surpassing methods trained on twenty times more data and as a new state of the art among open-source approaches. The claim the paper puts forward is that curation, not corpus size, is what the tuning signal actually depends on; the abstract reports one base model, so how far the selection transfers across model families is not established there.

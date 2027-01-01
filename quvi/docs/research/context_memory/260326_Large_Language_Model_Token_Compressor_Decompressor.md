# Large Language Model as Token Compressor and Decompressor

**Source** arXiv · 2026-03-26 · [original](https://arxiv.org/abs/2603.25340) · Wenbing Li, Zikai Song, Jielei Zhang, Tianhao Zhao, Junkai Lin, Huipeng Guo, Yiran Wang, Wei Yang (corresponding)
**Difficulty** L3 · **Verdict** CORE

## Abstract

This work presents a new perspective: an off-the-shelf LLM itself can serve as an excellent token compressor and decompressor. It designs a self-expressive autoencoding training framework that fine-tunes a pretrained LLM to translate long text into compact discrete variable-length latent codes — named Z-tokens — and to accurately reconstruct the original text from them. The representation is content-adaptive: it allocates more Z-tokens to semantically dense regions and aggressively compresses redundant, predictable regions. Implemented with lightweight LoRA-based adapter heads, it achieves up to 18× token reduction on Wikipedia, CNN/DailyMail, HotpotQA, and Qulac-style long-query datasets while preserving reconstruction accuracy and downstream performance. By supporting prompt compression and direct autoregressive generation in the Z-token space, it offers a path toward token-efficient long-context inference.

⚠️ **Three claims in that abstract do not survive the body.**
- **"Qulac-style long-query datasets" is never evaluated.** The word `Qulac` appears exactly once in the paper — in the abstract. The actual experimental suite is **six** datasets: Wikipedia, CNN/DailyMail, HotpotQA, **NarrativeQA, QASPER, QuALITY**.
- **"Up to 18×" is a single incidental observation, not an operating point.** Every reported experiment runs at a *nominal* **4× or 8×** ratio (effective 5.1× and 9.4×, since variable-length compression overshoots). The 18× figure comes from one sentence in §4.4 — "we also observed that we can achieve a compression ratio of 18× **for some inputs**" — with no accompanying quality number.
- **Reconstruction is lossy and degrades steeply.** BLEU-4 is 99.31 at 4× and 96.28 at 8×, but **54.3 at 16×**. "Reconstruct the original text exactly" holds only in the low-ratio regime.

⚠️ **Scale**: the base model is **Qwen3-0.6B** (with 1.7B and 4B also tested for reconstruction). This is a small-model result throughout. *(The paper's own implementation paragraph says "Qwen3-0.4B, Qwen3-1.7B, and Qwen3-4B" and then "unless otherwise specified, the base LLM is Qwen3-0.6B" — an internal inconsistency; the tables use 0.6B.)*

## Progression

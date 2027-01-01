# Attention Amnesia in Hybrid LLMs: When CoT Fine-Tuning Breaks Long-Range Recall, and How to Fix It

**Source** arXiv preprint · 2026-06-09 · [original](https://arxiv.org/abs/2606.11052) · Xinyu Zhou\*, Zhiwei Li, Zhijiang Guo† (**LARK, HKUST(GZ)** / HKUST); Boyu Zhu\* (**UCL**); Yi Xu (**Mistral AI**); Yingfa Chen (**Tsinghua**); Huiming Wang† (**SUTD**) — \*equal, †corresponding
**Difficulty** L3 · **Verdict** CORE
- **Code**: https://github.com/LARK-AI-Lab/QK-Restore

## Abstract

Chain-of-thought (CoT) supervised fine-tuning (SFT) is widely used to improve reasoning ability, but this paper discovers that it **systematically breaks the long-context recall of hybrid linear-attention models**. Across several architectures such as HypeNet·Jet-Nemotron, Needle-In-A-Haystack (NIAH) retrieval performance degrades sharply after CoT-SFT, and the degradation grows larger with harder retrieval settings and longer context windows (e.g., HypeNet-9B on NIAH-S2@256K from 67.2% → 9.4%). The authors attribute this phenomenon to **CoT-SFT biasing the attention gradient toward short-range patterns and thereby disrupting the query-key projections (W_Q, W_K) responsible for long-range routing**. Building on this observation, they propose **QK-Restore**, a **training-free method that reverts only W_Q·W_K to the pre-SFT checkpoint** while preserving all other post-SFT parameters. They additionally introduce a **Procrustes variant** that trades off routing preservation against reasoning adaptation. QK-Restore consistently restores long-context capability at zero training cost across several architectures while maintaining reasoning performance (e.g., HypeNet-5B's S3@256K from 65.4% → 76.4%, with reasoning performance preserved).

## Progression
- **peer** [Why Fine-Tuning Encourages Hallucinations and How to Fix It](260416_Why_Fine_Tuning_Encourages_Hallucinations_And_How_To_Fix_It.md) · 260416 · [Reasoning-Trace Collapse: Evaluating the Loss of Explicit Reasoning During Fine-Tuning](260520_Reasoning_Trace_Collapse_Loss_Explicit_Reasoning_During_Fine_Tuning.md) · 260520
- **see also** [Why Supervised Fine-Tuning Fails to Learn: A Systematic Study of Incomplete Learning in Large Language Models](260411_Why_SFT_Fails_To_Learn_Incomplete_Learning.md) · 260411

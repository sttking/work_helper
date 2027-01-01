# Distribution Corrected Offline Data Distillation for Large Language Models

**Source** arXiv preprint · 2026-05-13 · [original](https://arxiv.org/abs/2605.14071) · Yumeng Zhang, Zhengbang Yang, Yevin Nikhel Goonatilake, Zhuangdi Zhu (George Mason University)
**Difficulty** L3 · **Verdict** CORE

## Abstract

Distilling the reasoning traces of a strong LLM into a small LLM is promising in resource-constrained settings, but a fundamental trade-off exists — **offline distillation** (using teacher-generated traces) is sample-efficient and high in supervision quality, but because the student conditions on the teacher prefix during training while autoregressing over its own self-generated prefix at inference, the resulting **distributional drift** accumulates error over long trajectories. **On-policy / self-distillation** is closer to the inference distribution but online sampling is expensive and the early trace quality is low. This paper proposes a **distribution-correction framework** that corrects teacher-student drift while preserving the efficiency and supervision quality of offline data — it adaptively weights the teacher supervision that better aligns with the student's on-policy distribution. On GSM8K, MATH, MATH500, AMC, AIME, and OlympiadBench it improves accuracy and reasoning-trace stability over prior offline distillation.

## Progression
- **next** [Eric Jang – Building AlphaGo from scratch](../foundations/260515_Blog_Eric_Jang_Building_AlphaGo_From_Scratch.md) · 260515
- **peer** [MinT: Managed Infrastructure for Training and Serving Millions of LLMs](260513_Paper_MinT_Managed_Infrastructure_Training_Serving_Millions_LLMs.md) · 260513
- **see also** [Compress-Distill: Reasoning Trace Compression for Efficient Knowledge Distillation](260604_Compress_Distill_Reasoning_Trace_Compression_For_Efficient_Knowledge_Distillation.md) · 260604

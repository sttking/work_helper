# How Small Can You Go? A Controlled Study of LoRA Rank, Target Modules, and Quantization Trade-offs for Text-to-SQL on a 60M-Parameter Model

**Source** arXiv preprint · 2026-07-28 · [original](https://arxiv.org/abs/2607.25583) · Mahendra Singh Rathor, Anagheem Azzam
**Difficulty** L2 · **Verdict** KEEP

## Abstract

PEFT and low-bit quantization are standard tools for adapting models under tight compute budgets, but their **interaction** is usually studied on billion-parameter models where the design space is expensive to sweep. This paper asks the complementary question on a fully reproducible **60M-parameter encoder-decoder (T5-small)** against a single-table text-to-SQL benchmark (**WikiSQL**): how much task accuracy does each efficiency knob actually cost? It runs a controlled, **single-variable** study over (i) LoRA rank r ∈ {2, 4, 8, 16, 32}, (ii) the set of adapted modules, and (iii) numerical precision, reporting task accuracy **alongside** trainable parameters, peak training memory, inference latency, and throughput — framing adaptation as a constrained trade-off rather than an accuracy-only objective. Headline: **LoRA r=16 reaches 59.6% exact-match vs 71.2% for full fine-tuning** (an 11.6-point gap) while training **<1% of parameters** and using **31% less peak GPU memory**; **rank beyond 16 buys nothing measurable**. QLoRA at INT8 and NF4 lands at **52.8%** and **53.2%** at **0.60 GB** each. All code, configurations, and logs released.

## Progression
- **peer** [Democratizing AI with Small Language Models: Structured Benchmarking and Parameter-Efficient Fine-Tuning for Local Deployment](260505_Paper_Democratizing_AI_With_Small_Language_Models_Structured_Benchmarking_PEFT.md) · 260505 · [Beam Search, Self-Consistency, and the Limits of Inference-Time Scaling for Grammar-Constrained Text-to-SQL in Small Language Models](../nl2sql/260826_Paper_Beam_Search_Self_Consistency_And_The_Limits_Of_Inference_Time_Scaling_For_Grammar_Constrained_Text_To_SQL.md) · 260826

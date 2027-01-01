# Internalizing Tool Knowledge in Small Language Models via QLoRA Fine-Tuning

**Source** arXiv preprint · 2026-05-18 · [original](https://arxiv.org/abs/2605.17774) · Yuval Shemla, Ayal Yakobe, Tanmay Agarwal, Kaoutar El Maghraoui (**Columbia University**); Dhaval Patel (**IBM Research**) — the last two were missing from the earlier record
**Difficulty** L2 · **Verdict** CORE

## Abstract

LLMs are increasingly used as the planning component of agentic systems, but conventional tool-use pipelines must include the full tool schema in every prompt, incurring large token overhead and constraining the practicality of small models. This paper investigates whether, by **internalizing** tool-use knowledge inside an SLM through parameter-efficient fine-tuning, structured planning is possible at inference without explicit tool descriptions. With AssetOpsBench as the main benchmark, it fine-tunes Gemma 4 E4B and Qwen3-4B with 8-bit QLoRA on roughly 1,700 tool-use examples (tool knowledge, question-to-plan mapping, execution-style traces). Under **description-free inference** (no tool catalog in the prompt), the fine-tuned models outperform an unfine-tuned baseline given the full tool description, reducing input length by **94.7%** (~2,400 → ~128 tokens) while improving structural / LLM-judge planning scores.

> ⚠️ The earlier note recorded **82.6%**; the paper's figure is **94.7%**. Two further corrections below: the data-composition ablation **inverts** what was recorded, and catastrophic forgetting is not a hypothetical risk but a **measured cost** — Qwen3-4B retains only **61.3%** of its baseline MCQ accuracy.

## Progression
- **peer** [Achieving Human-Level Document Extraction with AI_EXTRACT Fine-Tuning](260529_blog_snowflake_arctic_extract_fine_tuning_human_level_extraction.md) · 260529 · [Domain-Adapted Small Language Models with Hybrid Post-Processing: Achieving Cost-Efficient, Low-Latency Multi-Label Structured Prediction via LoRA Fine-Tuning on Scarce Data](260604_Domain_Adapted_Small_Language_Models_With_Hybrid_Post_Processing_Multi_Label_Structured_Prediction.md) · 260604

# Reasoning-Trace Collapse: Evaluating the Loss of Explicit Reasoning During Fine-Tuning

**Source** arXiv preprint · 2026-05-20 · [original](https://arxiv.org/abs/2605.21127) · Lukas Twist, Helen Yannakoudakis, Jie M. Zhang (all King's College London)
**Difficulty** L3 · **Verdict** CORE

## Abstract

Explicit reasoning models are trained to emit an intermediate reasoning trace before the final answer, but downstream fine-tuning is often done on ordinary instruction-response data that has no such trace. This paper shows that this mismatch induces **reasoning-trace collapse** — the phenomenon in which a fine-tuned model keeps producing plausible final answers yet loses the structurally valid explicit reasoning trace that made it a reasoning model in the first place. It presents a structural evaluation framework that separates answer correctness from reasoning-trace validity and measures valid / empty / missing / truncated reasoning together with reasoning-conditioned task performance. Analyzing four open-weight reasoning models with this framework, it finds that standard SFT (supervised fine-tuning) can rapidly suppress valid reasoning traces and that answer-only metrics substantially mask this failure — across several settings, performance conditioned on valid reasoning stays high while the rate at which valid reasoning occurs drops sharply. Furthermore, it shows that a simple **loss-masking** strategy greatly mitigates the collapse even without teacher-generated reasoning traces.

## Progression
- **prev** [Grow, Don't Overwrite: Fine-tuning Without Forgetting](260309_Grow_Dont_Overwrite_Fine_Tuning_Without_Forgetting.md) · 260309
- **prev** [On Catastrophic Forgetting in Low-Rank Decomposition-Based Parameter-Efficient Fine-Tuning](260310_Catastrophic_Forgetting_Low_Rank_PEFT.md) · 260310
- **prev** [On the Role of Reasoning Patterns in the Generalization Discrepancy of Long Chain-of-Thought Supervised Fine-Tuning](260402_Reasoning_Patterns_Long_CoT_SFT_Generalization.md) · 260402
- **peer** [Fine-Tuning Without Forgetting via Loss-Adaptive Learning Rates](260519_Paper_Fine_Tuning_Without_Forgetting_Via_Loss_Adaptive_Learning_Rates.md) · 260519 · [Compress-Distill: Reasoning Trace Compression for Efficient Knowledge Distillation](260604_Compress_Distill_Reasoning_Trace_Compression_For_Efficient_Knowledge_Distillation.md) · 260604 · [Attention Amnesia in Hybrid LLMs: When CoT Fine-Tuning Breaks Long-Range Recall, and How to Fix It](260609_Paper_Attention_Amnesia_In_Hybrid_LLMs_When_CoT_Fine_Tuning_Breaks_Long_Range_Recall.md) · 260609 · [OraclePhys: A Systematic Framework for LLM Fine-Tuning on Structural Mechanics](260817_Paper_OraclePhys_A_Systematic_Framework_For_LLM_Fine_Tuning_On_Structural_Mechanics.md) · 260817

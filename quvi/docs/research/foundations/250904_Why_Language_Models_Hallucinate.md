# Why Language Models Hallucinate

**Source** arXiv · 2025-09-04 · [original](https://arxiv.org/abs/2509.04664) · Adam Tauman Kalai, Ofir Nachum, Santosh S. Vempala, Edwin Zhang (OpenAI, Georgia Tech)
**Difficulty** L4 · **Verdict** CORE

## Abstract
Analyzes, from a computational learning theory perspective, the **structural cause** of the phenomenon in which an LLM, when uncertain, generates plausible but false statements (hallucinations) instead of answering "I don't know." **Whereas [GSM-Symbolic (241007)](241007_GSM_Symbolic_Understanding_Limitations_Mathematical_Reasoning_LLMs.md) empirically demonstrated mathematical reasoning's dependence on pattern matching, this paper proves from a computational learning theory perspective that hallucination inevitably arises from natural statistical pressure even on error-free training data, and points out the structural problem of binary grading rewarding guessing.** It proves that hallucination inevitably arises due to natural statistical pressure even when there are no errors in the training data, and shows that most benchmarks use binary grading (0-1 scoring), structurally rewarding guessing over expressions of uncertainty. Instead of adding a new hallucination-detection benchmark, it proposes **modifying the scoring scheme of existing evaluation metrics** (introducing a confidence threshold).

## Progression
- **prev** [GSM-Symbolic: Understanding the Limitations of Mathematical Reasoning in Large Language Models](241007_GSM_Symbolic_Understanding_Limitations_Mathematical_Reasoning_LLMs.md) · 241007
- **next** [Why Fine-Tuning Encourages Hallucinations and How to Fix It](../model_training/260416_Why_Fine_Tuning_Encourages_Hallucinations_And_How_To_Fix_It.md) · 260416
- **next** [The Anatomy of Uncertainty in LLMs](260326_The_Anatomy_Of_Uncertainty_In_LLMs.md) · 260326

# Magpie: Alignment Data Synthesis from Scratch by Prompting Aligned LLMs with Nothing

**Source** ICLR 2025 · 2024-06-12 · [original](https://arxiv.org/abs/2406.08464) · Zhangchen Xu, Fengqing Jiang, Luyao Niu, Yuntian Deng, Radha Poovendran, Yejin Choi, Bill Yuchen Lin (University of Washington, MBZUAI, Allen Institute for AI)
**Difficulty** L2 · **Verdict** CORE

## Abstract

**[Self-Instruct(221220)](221220_Self_Instruct_Aligning_LMs_With_Self_Generated_Instructions.md) automatically generated 52K data points from 175 seed instructions, lowering the cost barrier of instruction tuning, but it still required seed data and prompt design.** We propose **Magpie**, a method for automatically generating large-scale instruction data from an aligned LLM with **no prompt given at all**. The core insight: a model that is already instruction-tuned generates user questions on its own when given only a system-prompt template. With this mechanism the authors generate **two datasets from two different source models** — **Magpie-Air (3M pairs, from Llama-3-8B-Instruct)** and **Magpie-Pro (1M pairs, from Llama-3-70B-Instruct)**, plus 300K multi-turn variants of each — and filter each down to a **300K high-quality subset**. A Llama-3-8B-Base model fine-tuned on Magpie-Pro-300K-Filtered **beats** the official Llama-3-8B-Instruct trained on >10M examples with SFT+RLHF (AlpacaEval 2 LC **25.08%** vs **22.92%**), and Magpie-Air-300K roughly matches it (22.66%). It is a zero-resource approach requiring no prompt engineering, no seed data, and no human labeling at all.

## Progression
- **prev** [Self-Instruct: Aligning Language Models with Self-Generated Instructions](221220_Self_Instruct_Aligning_LMs_With_Self_Generated_Instructions.md) · 221220
- **prev** [LESS: Selecting Influential Data for Targeted Instruction Tuning](240206_LESS_Selecting_Influential_Data_For_Targeted_Instruction_Tuning.md) · 240206 — LESS selects from existing data; Magpie generates it from scratch (LESS can further select Magpie output)
- **next** [AgenticAI-DialogGen: Topic-Guided Conversation Generation for Fine-Tuning and Evaluating Short- and Long-Term Memories of LLMs](260414_AgenticAI_DialogGen_Topic_Guided_Conversation_Generation.md) · 260414

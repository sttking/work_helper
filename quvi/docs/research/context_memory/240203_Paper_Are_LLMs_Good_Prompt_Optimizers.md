# Are Large Language Models Good Prompt Optimizers?

**Source** arXiv preprint · 2024-02-03 · [original](https://arxiv.org/abs/2402.02101) · Ruotian Ma, Xiaolei Wang, Xin Zhou, Jian Li, Nan Du, Tao Gui, Qi Zhang, Xuanjing Huang — **Fudan University** (School of Computer Science; Institute of Modern Languages and Linguistics) and **Tencent AI Lab**
**Difficulty** L2 · **Verdict** CORE

## Abstract

LLM-based automatic prompt optimization uses an LLM as a prompt optimizer to self-reflect and refine prompts. This approach shows promising performance, but the underlying mechanism has not been explored. The authors comprehensively study the actual mechanism of the LLM optimizer and report key findings: **the LLM optimizer fails to identify the true cause of errors during reflection and is biased toward its own prior knowledge.** Furthermore, even when the reflection is semantically valid, a single refinement step often fails to generate an appropriate prompt for the target model — partly due to the target model's unpredictable behavior. Based on these observations, they propose the **Automatic Behavior Optimization (ABO)** paradigm, which directly optimizes the target model's behavior.

## Progression
- **next** [TextReg: Mitigating Prompt Distributional Overfitting via Regularized Text-Space Optimization](260520_Paper_TextReg_Mitigating_Prompt_Distributional_Overfitting_Regularized_Text_Space.md) · 260520 — Diagnoses reflection bias in LLM optimizers — TextReg's gradient purification partially addresses this by filtering case-specific patches
- **next** [Compiling Agentic Workflows into LLM Weights: Near-Frontier Quality at Two Orders of Magnitude Less Cost](../model_training/260522_Paper_Compiling_Agentic_Workflows_Into_LLM_Weights.md) · 260522 — Are LLMs Good Optimizers proposes Automatic Behavior Optimization (optimize behavior not prompts); Compiling into Weights realizes this by baking procedure into weights
- **next** [Textual Gradients are a Flawed Metaphor for Automatic Prompt Optimization](251215_Paper_Textual_Gradients_Flawed_Metaphor_Automatic_Prompt_Optimization.md) · 251215
- **next** [System Prompt Optimization with Meta-Learning](250514_Paper_MetaSPO_System_Prompt_Optimization_Meta_Learning.md) · 250514 — single-loop LLM-optimizer failure diagnosis (ABO) -> MetaSPO stratifies the failing loop into a bilevel system/user structure

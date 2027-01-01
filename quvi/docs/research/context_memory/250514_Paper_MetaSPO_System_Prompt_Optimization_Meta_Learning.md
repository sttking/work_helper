# System Prompt Optimization with Meta-Learning

**Source** NeurIPS 2025 · 2025-05-14 · [original](https://arxiv.org/abs/2505.09666) · Yumin Choi, Jinheon Baek, Sung Ju Hwang (KAIST, DeepAuto.ai)
**Difficulty** L3 · **Verdict** CORE

## Abstract

Unlike existing prompt optimization that focuses on the task-specific user prompt, this paper proposes a bilevel problem that **optimizes the system prompt via meta-learning**. **Where [Are LLMs Good Prompt Optimizers? (240203)](240203_Paper_Are_LLMs_Good_Prompt_Optimizers.md) diagnosed why the single-loop LLM prompt optimizer fails — reflection biased toward the optimizer's own prior knowledge, one refinement step insufficient against the target model's unpredictable behavior — and answered by leaving prompt space for behavior optimization (ABO), MetaSPO stays in prompt space and instead adds a level: that failing single loop becomes the inner user-prompt loop beneath an outer system-prompt loop meta-trained across a task distribution.** It optimizes the system prompt in the outer loop and the task-specific user prompt in the inner loop, meta-training across diverse user prompts and datasets. Validating generalization on 14 unseen datasets × 5 domains, it achieves performance improvements on 85% of user prompts and reaches equivalent performance with **80% fewer optimization iterations** and **75% less data** than the baseline.

## Progression
- **prev** [Are Large Language Models Good Prompt Optimizers?](240203_Paper_Are_LLMs_Good_Prompt_Optimizers.md) · 240203 — single-loop LLM-optimizer failure diagnosis (ABO) -> MetaSPO stratifies the failing loop into a bilevel system/user structure
- **prev** [DSPy: Compiling Declarative Language Model Calls](../agent_engineering/231005_DSPy_Compiling_Declarative_Language_Model_Calls.md) · 231005 — unlinked differentiation-table row: DSPy optimizes per-module, MetaSPO the cross-module system prompt
- **next** [Reflective Context Learning: Studying the Optimization Primitives of Context Space](260403_Reflective_Context_Learning_Optimization_Primitives_Context_Space.md) · 260403
- **peer** [TextReg: Mitigating Prompt Distributional Overfitting via Regularized Text-Space Optimization](260520_Paper_TextReg_Mitigating_Prompt_Distributional_Overfitting_Regularized_Text_Space.md) · 260520 · 「MASPO: Joint Prompt Optimization for LLM-based Multi-Agent Systems」 · 260507
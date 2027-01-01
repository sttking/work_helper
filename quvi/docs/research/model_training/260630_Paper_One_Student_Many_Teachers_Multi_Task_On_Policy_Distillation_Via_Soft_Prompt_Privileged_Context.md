# One Student, Many Teachers: Multi-Task On-Policy Distillation via Soft-Prompt Privileged Context

**Source** arXiv preprint · 2026-06-30 · [original](https://arxiv.org/abs/2607.18293) · Yingzi Ma¹*, Zichen Zhu³*, Ming Jiang¹, Chaowei Xiao² — ¹**University of Wisconsin–Madison**, ²**Johns Hopkins University**, ³**Nanyang Technological University** (*equal contribution)
**Difficulty** L3 · **Verdict** CORE
- **Method name**: **PROMPTSD** — the record never named it

## Abstract
On-policy self-distillation (OPSD) teaches an LLM new skills via a teacher that shares the student's backbone and supervises its own rollouts. Existing teachers either **inject privileged context at the input** (inducing post-hoc rationalization) or **fine-tune weights** (accumulating drift and forgetting across tasks). **PROMPTSD**'s teacher differs from the student **only by a learnable soft prompt**: trained on `(x, y_gold)` pairs with the **backbone frozen**, the prompt yields a task-specific teacher that **preserves the student's exact representational geometry**. It extends to multi-task by routing each example in a merged corpus to its **corresponding soft-prompt teacher**, letting one student absorb knowledge from **K teachers in parallel**; at inference all prompts are discarded. On Qwen3-1.7B-Base and Phi-4-mini-instruct across four tasks (Science, Tool Use, Biology, Math), the single-task variant matches or exceeds full fine-tuning with orders-of-magnitude fewer parameters, and the multi-task variant hits the best overall average (**56.2** on Qwen3-1.7B-Base) while preserving general-capability benchmarks — where sequential SFT degrades both.

## Progression
- **prev** [Revisiting On-Policy Distillation: Empirical Failure Modes and Simple Fixes](260326_Revisiting_On_Policy_Distillation_Empirical_Failure_Modes_Simple_Fixes.md) · 260326
- **prev** [Building Multi-Task Agentic LLMs via Two-Phase Distillation](260629_Paper_Building_Multi_Task_Agentic_LLMs_Via_Two_Phase_Distillation.md) · 260629
- **peer** [The Physics of Multi-Turn Long-Horizon Planning: From Pre-training to Post-training via Single- and Multi-Teacher On-Policy Agentic Distillation](260727_Paper_Physics_Of_Multi_Turn_Long_Horizon_Planning_Agentic_Distillation.md) · 260727

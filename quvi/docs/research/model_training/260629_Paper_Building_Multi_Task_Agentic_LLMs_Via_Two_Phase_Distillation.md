# Building Multi-Task Agentic LLMs via Two-Phase Distillation

**Source** arXiv preprint · 2026-06-29 · [original](https://arxiv.org/abs/2606.30044) · Huaijie Wang¹*, Yi Wu¹, Kaifeng Lyu¹ (**Tsinghua University**); Shusheng Xu² (**Ant Group**) — *work done during an internship at Ant Group
**Difficulty** L3 · **Verdict** KEEP

## Abstract
A key step toward general-capability agents is training one model that performs many tasks. This paper studies building such a model by first training separate RL experts per individual task and then consolidating them via distillation, as an alternative to directly training a single model on the mixed-task distribution. The authors show that off-policy distillation degrades in the multi-task setting because of the mode-covering nature of forward KL: aggregating data across tasks introduces many behavioral modes that can exceed the student's capacity, forcing it to average behaviors and lose performance. On-policy distillation, by contrast, is mode-seeking but requires a strong initialization. From these two observations the paper proposes a two-phase recipe — off-policy distillation followed by on-policy refinement — and shows across conversational agents and text-based games that it matches single-task RL-expert performance on each task, whereas either distillation mode alone fails to.

## Progression
- **prev** [Revisiting On-Policy Distillation: Empirical Failure Modes and Simple Fixes](260326_Revisiting_On_Policy_Distillation_Empirical_Failure_Modes_Simple_Fixes.md) · 260326 — OPD strong-init requirement -> off-policy prepended
- **next** [One Student, Many Teachers: Multi-Task On-Policy Distillation via Soft-Prompt Privileged Context](260630_Paper_One_Student_Many_Teachers_Multi_Task_On_Policy_Distillation_Via_Soft_Prompt_Privileged_Context.md) · 260630

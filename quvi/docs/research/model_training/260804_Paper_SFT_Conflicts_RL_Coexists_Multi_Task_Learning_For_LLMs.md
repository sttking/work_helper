# SFT Conflicts, RL Coexists: A Theoretical and Empirical Analysis of Multi-Task Learning for LLMs

**Source** arXiv preprint · 2026-08-04 · [original](https://arxiv.org/abs/2608.03573) · Kejian Zhu, Zhuoran Jin, Shangqing Tu, Hongbang Yuan, Yushi Bai, Kang Liu, Juanzi Li, Jun Zhao (affiliations not listed on the arXiv abstract page)
**Difficulty** L3 · **Verdict** KEEP
- **Source access**: arXiv abstract page only; the proofs, the task suite, and the Parallel-RL implementation details are unverified.

## Abstract

"SFT suffers from severe task conflicts under multi-stage training, whereas RL enables stable coexistence across diverse tasks." The paper supplies a **theoretical account** of the asymmetry, not only empirics. Under SFT, cross-task interference is **norm-limited** — it "scal[es] with the absolute gradient magnitude," so a task with large gradients dominates and overwrites others. Under RL, interference is instead "bounded by the gradient variance induced by advantage normalization," which produces "near-orthogonal optimization directions across tasks." From that analysis the authors derive **Parallel-RL**, "a paradigm that decouples multi-task training, significantly improving efficiency and flexibility." Code is public.

## Progression
- **peer** [Enough is as good as a feast: A Comprehensive Analysis of How Reinforcement Learning Mitigates Task Conflicts in LLMs](260724_Paper_Enough_Is_As_Good_As_A_Feast_How_Reinforcement_Learning_Mitigates_Task_Conflicts_In_LLMs.md) · 260724 · [Post-Training is About States, Not Tokens: A State Distribution View of SFT, RL, and On-Policy Distillation](260521_Paper_Post_Training_About_States_Not_Tokens_State_Distribution_View.md) · 260521

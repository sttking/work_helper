# Enough is as good as a feast: A Comprehensive Analysis of How Reinforcement Learning Mitigates Task Conflicts in LLMs

**Source** arXiv preprint · 2026-07-24 · [original](https://arxiv.org/abs/2607.22039) · Zixuan Ren, Jinliang Lu, Junhong Wu, Yang Zhao, Dai Dai, Hua Wu, Haifeng Wang, Chengqing Zong (affiliations not listed on the arXiv abstract page)
**Difficulty** L2 · **Verdict** KEEP

## Abstract

Model merging consolidates several specialized models into one, and the literature has concentrated almost entirely on **better merge operators** applied to whatever checkpoints happen to be available. This paper moves the variable one step upstream: it asks how the **training paradigm** that produced the checkpoints — supervised fine-tuning versus reinforcement learning — affects how well they merge. Across **five representative tasks**, RL-trained models show **significantly reduced task conflict and less post-merge degradation** than SFT-trained ones. Three mechanisms are offered: on-policy data **constrains gradient magnitude**, so updates overwrite less prior knowledge; the optimization objective **progressively minimizes conflicting parameter updates** as it converges; and joint optimization over positive and negative examples steers models toward **unbiased, task-specific parameter regions**. The practical implication is that mergeability is decided partly at training time, not only at merge time.

## Progression
- **peer** [Predicting Mergeability of Parameter-Efficient Fine-Tuning Updates](260617_Paper_Predicting_Mergeability_Of_Parameter_Efficient_Fine_Tuning_Updates.md) · 260617 · [SFT Conflicts, RL Coexists: A Theoretical and Empirical Analysis of Multi-Task Learning for LLMs](260804_Paper_SFT_Conflicts_RL_Coexists_Multi_Task_Learning_For_LLMs.md) · 260804

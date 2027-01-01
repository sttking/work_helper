# Skills-Coach: A Self-Evolving Skill Optimizer via Training-Free GRPO

**Source** arXiv preprint · 2026-04-30 · [original](https://arxiv.org/abs/2604.27488) · Yu Tian, Jiawei Chen, Lifan Zheng, Mingxiang Tao, Xinyi Zeng, Zhaoxia Yin, Hang Su, Xian Sun
**Difficulty** L3 · **Verdict** CORE

## Abstract

Skills-Coach is an automated framework for self-evolution of the skills of an LLM-based agent. **As the extreme of the MT(paper)-2 RL cost-reduction progression that runs 「DeepSeekMath GRPO (240205)」 → [Minimalist LLM Reasoning (250415)](250415_Minimalist_LLM_Reasoning_Rejection_Sampling_To_Reinforce.md) → [It Takes Two (251001)](251001_It_Takes_Two_GRPO_Is_Secretly_DPO.md), it presents a training-free variant that runs a GRPO-style self-improvement loop with group comparison alone, without weight updates.** It consists of four modules — diverse task generation, lightweight optimization, comparative execution, traceable evaluation. It solves the ecosystem fragmentation problem while exploring the boundary of skill capability, and supports both virtual and real execution modes. On the Skill-X benchmark, composed of 48 diverse skills, it demonstrates large performance gains across a variety of categories, showing it to be a direct tool for more robust and adaptable LLM-based agents. The core is "training-free GRPO" — operating a GRPO-style self-improvement loop with no additional training; the paper frames the payoff as **"training time from hours to minutes"** and **"data requirements from thousands of samples to merely dozens."**

## Progression
- **prev** [A Minimalist Approach to LLM Reasoning: from Rejection Sampling to Reinforce](250415_Minimalist_LLM_Reasoning_Rejection_Sampling_To_Reinforce.md) · 250415
- **prev** [It Takes Two: Your GRPO Is Secretly DPO](251001_It_Takes_Two_GRPO_Is_Secretly_DPO.md) · 251001

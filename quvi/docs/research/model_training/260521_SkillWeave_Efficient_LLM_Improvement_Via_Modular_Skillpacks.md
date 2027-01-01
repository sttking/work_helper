# Skill Weaving: Efficient LLM Improvement via Modular Skillpacks

**Source** arXiv preprint · 2026-05-21 · [original](https://arxiv.org/abs/2605.22205) · Zhuo Li, Zesheng Shi, Weiyang Guo, Jing Li (Harbin Institute of Technology, Shenzhen); Guodong Du (The Hong Kong Polytechnic University); Weijun Yao, Yuan Zhou (Huawei Technologies); Jiabo Zhang (Shanghai Jiao Tong University)
**Difficulty** L3 · **Verdict** CORE

## Abstract

LLMs need specialization across diverse domains, but it is hard to satisfy multi-domain capacity and memory/inference constraints simultaneously. Keeping a separate model per domain causes memory to explode, while absorbing all domains into a single monolithic model creates capacity competition and interference. **SkillWeave** partitions the full capability of a general-purpose model into **skillpacks** — lightweight, domain-specific delta modules. Each skillpack holds only the delta added to the base weights (obtained by *self-generation + rule-based verification + online DPO*, not plain SFT), and combines with **SkillZip** — low-rank factorization plus full weight-and-activation quantization with double smoothing — to raise deployment efficiency. In the paper's own words, "a 9B SkillWeave model outperforms several baselines and even surpasses a 32B monolithic LLM, while achieving up to 4× speedup."

## Progression
- **prev** [LoRA: Low-Rank Adaptation of Large Language Models](210617_LoRA_Low_Rank_Adaptation_Of_Large_Language_Models.md) · 210617
- **prev** [Outrageously Large Neural Networks: The Sparsely-Gated Mixture-of-Experts Layer](../foundations/170123_Outrageously_Large_Neural_Networks_Sparsely_Gated_MoE.md) · 170123

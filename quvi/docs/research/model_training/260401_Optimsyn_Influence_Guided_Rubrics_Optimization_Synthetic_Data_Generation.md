# Optimsyn: Influence-Guided Rubrics Optimization for Synthetic Data Generation

**Source** arXiv preprint · 2026-04-01 · [original](https://arxiv.org/abs/2604.00536) · Zhiting Fan, Ruizhe Chen, Tianxiang Hu, Ru Peng, Zenan Huang, Haokai Xu, Yixin Chen, Jian Wu, Junbo Zhao, Zuozhu Liu
**Difficulty** L3 · **Verdict** CORE

## Abstract
An LLM's downstream performance depends heavily on abundant SFT data, but systematic methods for improving the quality of synthetic data have been lacking. Optimsyn proposes a framework that leverages influence estimation to optimize rubrics (data-generation guidelines) based on feedback from the target model. The core is an optimizer-aware estimator: it quantifies, via gradient information, the degree to which each synthetic sample contributes to the target model's task-specific objective, then uses this influence score as a reward to adapt the rubric generator via reinforcement learning (GRPO). It removes the brittle loop of expert manual rubric design and enables high-quality synthetic data generation without domain expertise.

## Progression
- **next** [AgenticAI-DialogGen: Topic-Guided Conversation Generation for Fine-Tuning and Evaluating Short- and Long-Term Memories of LLMs](260414_AgenticAI_DialogGen_Topic_Guided_Conversation_Generation.md) · 260414
- **next** [Designing synthetic datasets for the real world: Mechanism design and reasoning from first principles](260416_blog_google_simula_synthetic_datasets_first_principles.md) · 260416
- **next** [CRAFT: Clustering Rubrics to Diagnose Weak LLM Capabilities and Generate Targeted Fine-Tuning Data](260717_Paper_CRAFT_Clustering_Rubrics_To_Diagnose_Weak_LLM_Capabilities_And_Generate_Targeted_Fine_Tuning_Data.md) · 260717 — rubric-driven synthetic data generation

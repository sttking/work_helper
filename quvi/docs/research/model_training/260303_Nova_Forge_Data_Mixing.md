# Building Specialized AI Without Sacrificing Intelligence: Nova Forge Data Mixing in Action

**Source** AWS · 2026-03-03 · [original](https://aws.amazon.com/blogs/machine-learning/building-specialized-ai-without-sacrificing-intelligence-nova-forge-data-mixing-in-action/) · AWS (Machine Learning Blog) — Yuan Wei, Xin Hao, Sharon Li
**Difficulty** L2 · **Verdict** CORE

## Summary
- A single controlled experiment: blending vendor-curated data into a fine-tuning mix prevents catastrophic forgetting at a small, measured cost in domain accuracy.
- Fine-tuning Amazon Nova 2 Lite on customer VOC classification data alone lifts domain F1 from 0.387 to 0.5537 while collapsing MMLU from 0.75 to 0.47.
- A 75% customer / 25% Nova-curated mix holds MMLU at 0.74 and still gains 12 VOC points; Qwen3-30B-A3B trained customer-only falls to MMLU 0.0038, losing instruction-following.

## Progression
Whereas [Reinforcement Fine-Tuning for Amazon Nova](260226_Reinforcement_Fine_Tuning_Amazon_Nova.md) introduced RFT techniques that customize a model without large-scale labeling using two reward functions, RLVR and RLAIF, this article is its follow-up: it tackles head-on the catastrophic forgetting that arises during fine-tuning, presenting an "open training" paradigm that mixes Amazon-curated data with customer proprietary data across all stages from pretraining through post-training.

- **prev** [Reinforcement Fine-Tuning for Amazon Nova](260226_Reinforcement_Fine_Tuning_Amazon_Nova.md) · 260226
- **next** [Replaying pre-training data improves fine-tuning](260305_Replaying_Pre_Training_Data_Improves_Fine_Tuning.md) · 260305
- **see also** [Data Quality Is the Compute Multiplier — Ari Morcos, DatologyAI](260731_Blog_Data_Quality_Is_The_Compute_Multiplier_Ari_Morcos.md) · 260731

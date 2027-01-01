# Reinforcement Fine-Tuning for Amazon Nova: Teaching AI Through Feedback

**Source** AWS · 2026-02-26 · [original](https://aws.amazon.com/blogs/machine-learning/reinforcement-fine-tuning-for-amazon-nova-teaching-ai-through-feedback/) · AWS (Machine Learning Blog)
**Difficulty** L3 · **Verdict** CORE

## Summary
- Reinforcement Fine-Tuning customizes Nova by scoring attempts instead of imitating ground truth, so a representative prompt set plus a reward function replaces a large labeled dataset.
- Two reward flavors ride the same Lambda slot: RLVR rule-based graders for objective tasks like code and math, RLAIF AI judges for subjective ones like helpfulness or brand voice.
- RFT is not a drop-in for SFT — it has a capability floor, because GRPO needs a mix of success and failure across the attempts and gets no gradient from a model that never or always succeeds.

## Progression
- **prev** [Agent Reinforcement Fine-Tuning](251209_openai_agent_reinforcement_fine_tuning.md) · 251209
- **next** [Building Specialized AI Without Sacrificing Intelligence: Nova Forge Data Mixing](260303_Nova_Forge_Data_Mixing.md) · 260303

# What's the deal with mid-training?

**Source** Vintage Data · 2025-01-02 · [original](https://vintagedata.org/blog/posts/what-is-mid-training) · Pierre-Carl Langlais (Vintage Data / Pleias)
**Difficulty** L2 · **Verdict** CORE

## Summary
- Mid-training is emerging as a distinct stage — 10–300B tokens, between pretraining's trillions and post-training's few hundred million — and the labs were running it before anyone had named it.
- It does five jobs: domain/language extension, long-context extension, quality training, synthetic-data scaling, and — speculatively — RL, whose pipelines are near-identical to synthetic data's.
- The prediction is absorption rather than permanence: "What is the future of mid-training? Likely plain training."

## Progression
Where [「Is Fine-Tuning Still Valuable?」](240327_Is_Fine_Tuning_Still_Valuable.md) clearly defined the value and role of fine-tuning as learning syntax/style/rules, this piece widens the view of the training pipeline to systematize a new stage — mid-training, located between pretraining and post-training — and analyzes five core uses including quality learning, synthetic data, and RL integration.

- **prev** [Is Fine-Tuning Still Valuable?](240327_Is_Fine_Tuning_Still_Valuable.md) · 240327
- **prev** [The Hierarchy of Needs for Training Dataset Development](241015_blog_hierarchy_of_needs_training_dataset_development.md) · 241015
- **prev** [RoFormer: Enhanced Transformer with Rotary Position Embedding](../foundations/210420_RoFormer_Enhanced_Transformer_Rotary_Position_Embedding.md) · 210420
- **next** [Training as we know it might end](../foundations/260208_Training_As_We_Know_It_Will_End.md) · 260208
- **next** [Synthetic Pretraining](260208_Synthetic_Pretraining.md) · 260208
- **empirical_backup** [MidTool: Mid-training Data Synthesis for Agentic Tool Use](260820_Paper_MidTool_Mid_Training_Data_Synthesis_For_Agentic_Tool_Use.md) · 260820
- **peer** [Lessons From the Leaderboard: What 5,000+ Kagglers Taught Us About Improving AI Reasoning](260714_Blog_Lessons_From_The_Leaderboard_What_5000_Kagglers_Taught_Us_About_Improving_Ai_Reasoning.md) · 260714

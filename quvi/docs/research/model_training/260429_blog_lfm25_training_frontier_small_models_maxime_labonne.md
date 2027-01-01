# Everything I Learned Training Frontier Small Models — Maxime Labonne, Liquid AI

**Source** Maxime Labonne, Liquid AI · 2026-04-29 · [original](https://www.youtube.com/watch?v=fLUtUkqYHnQ) · Maxime Labonne (Head of Pre-training, Liquid AI) — AI Engineer World's Fair
**Difficulty** L4 · **Verdict** CORE

## Summary

- "A small model is not a scaled-down version of a large model but a different learning problem in itself" — memory-bound, task-specific, latency-sensitive constraints drive every choice.
- Doom looping is the defining pathology at this scale and needs all three post-training stages: SFT barely moves it, on-policy length-normalized DPO drops it, RL with a repetition penalty ends it.
- The knowledge a 350M model cannot hold is filled with tools rather than parameters, so agentic RL for tool-call reliability is where the small model's real differentiator lies.

## Progression
This talk is a follow-up that goes one step deeper into a training recipe specialized for sub-1B edge models, after the same speaker's 「Everything you need to know about Fine-tuning and Merging LLMs」 organized the general methodology of fine-tuning and model merging. Where 「A Guide to Reinforcement Learning Post-Training for LLMs: PPO, DPO, GRPO, and Beyond」 compared post-training algorithms from an algorithm perspective, this talk presents, as a practical recipe, how the same algorithms circumvent the unique pathologies (doom looping, capability interference, cold-start sensitivity) they encounter at small-model scale. Where 「Phi-4-reasoning-vision and the lessons of training a multimodal reasoning model」 covered Microsoft's small reasoning model post-training, this talk solves the same problem (the doom loop of reasoning small models) from Liquid AI's perspective via a DPO data pipeline and an RL repetition penalty. Where [Synthetic Pretraining](260208_Synthetic_Pretraining.md) takes a pre-training data synthesis perspective, this talk emphasizes data operations that generalize at the post-training stage via cold-start SFT data and RL environment diversity.

- **prev** [Synthetic Pretraining](260208_Synthetic_Pretraining.md) · 260208

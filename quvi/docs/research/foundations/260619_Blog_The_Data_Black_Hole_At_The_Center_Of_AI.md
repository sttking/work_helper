# The data black hole at the center of AI

**Source** Dwarkesh Patel · 2026-06-19 · [original](https://www.dwarkesh.com/p/the-sample-efficiency-black-hole) · Dwarkesh Patel (Dwarkesh Podcast / dwarkesh.com)
**Difficulty** L2 · **Verdict** KEEP

## Summary
- The driver of AI progress is data, not architecture: sample efficiency itself has not improved, and the human-model gap is close to a million fold.
- Because parameter scaling buys only ~10x off the data requirement under Chinchilla, scaling the current approach cannot close that gap — humans are on a different learning curve.
- Yet inefficiency need not be fatal for white-collar automation: one training run amortizes across billions of deployed sessions, which no human learner can do.

## Progression
This post is a sequel to 「Why I don't think AGI is right around the corner (250801)」. Where the prior piece identified the absence of continual learning (on-the-job learning) as AGI's core bottleneck and analyzed the AGI timeline as lognormal, this piece goes one level deeper, locating the **root cause of that bottleneck in the sample-efficiency gap**. The prior piece observed that "models can't incrementally improve from experience"; this one gives the quantitative reason — "why? because humans learn from 200M tokens while models need 100T, a 1-million-times-less-efficient learner." The Chinchilla 10× ceiling and the genome/deaf rebuttals add a new mechanistic foundation to the prior piece's timeline pessimism.

- **next** [The next big breakthrough will be AIs learning on the job](260626_Blog_The_Next_Big_Breakthrough_Will_Be_AIs_Learning_On_The_Job.md) · 260626 — Sharpens the sample-efficiency black hole — this piece adds a mechanism and a shift in stance on RLVR on top
- **next** [8 Predictions for the Era of Continual Learning](260807_Blog_8_Predictions_For_The_Era_Of_Continual_Learning.md) · 260807 — AF(blog)-CL stage 2: sample efficiency as the root cause
- **see also** [Andrej Karpathy — "We're summoning ghosts, not building animals"](251017_andrej_karpathy_summoning_ghosts_not_building_animals.md) · 251017 · [Ilya Sutskever – We're moving from the age of scaling to the age of research](251125_ilya_sutskever_age_of_scaling_to_age_of_research.md) · 251125 · [ATLAS: Adaptive Transfer Scaling Laws for Multilingual Pretraining, Finetuning, and Decoding the Curse of Multilinguality](../model_training/251024_Paper_ATLAS_Adaptive_Transfer_Scaling_Laws_For_Multilingual_Pretraining_Finetuning_And_Decoding_The_Curse_Of_Multilinguality.md) · 251024

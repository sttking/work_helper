# Reinforcement Learning via Self-Distillation

**Source** arXiv 2601.20802 · 2026-01-28 · [original](https://arxiv.org/abs/2601.20802) · Jonas Hübotter, Lejs Behric, Anton Baumann, Daniel Marta, Ido Hakimi, Thomas Kleine Buening, Andreas Krause (**ETH Zurich**); Frederike Lübeck, Marco Bagatella (**MPI for Intelligent Systems**); Idan Shenfeld (**MIT**); Carlos Guestrin (**Stanford**)
**Difficulty** L3 · **Verdict** CORE

## Abstract

RLVR (Reinforcement Learning with Verifiable Rewards), dominant in LLM post-training, relies only on a single scalar reward per attempt, giving it a **severe credit-assignment bottleneck**. Yet many verifiable environments actually provide **rich token-level text feedback** such as runtime errors, judge evaluations, and unit-test messages. This paper formalizes this as *reinforcement learning with rich feedback* and proposes **Self-Distillation Policy Optimization (SDPO)**. Without an external teacher or an explicit reward model, SDPO uses the policy's own *feedback-conditioned predictions* as a self-teacher to convert tokenized feedback into a dense training signal. SDPO reaches the same performance as GRPO with 4× fewer generations on LiveCodeBench v6, and improves inference efficiency (short generation × high accuracy) even in scalar-only environments.

## Progression
- **next** [Scaling up Continual Learning — Ronak Malde, Trajectory](260812_Blog_Scaling_Up_Continual_Learning_Ronak_Malde_Trajectory.md) · 260812 — Introduced SDPO itself (RLVR scalar as credit-assignment bottleneck, feedback-conditioned self-teacher); this talk is independent production scaling of the same algorithm, not the same group's follow-up
- **next** [Bringing Continual Learning into Enterprises — Samuel Denton, Applied Compute](260812_Blog_Bringing_Continual_Learning_Into_Enterprises_Samuel_Denton_Applied_Compute.md) · 260812 — Shared foundation: the policy's own hint-conditioned predictions as self-teacher, no external teacher or reward model
- **see also** [Learning on the Job: The Future of Post-Training — Raymond Feng, Applied Compute](260731_Blog_Learning_On_The_Job_The_Future_Of_Post_Training_Raymond_Feng.md) · 260731

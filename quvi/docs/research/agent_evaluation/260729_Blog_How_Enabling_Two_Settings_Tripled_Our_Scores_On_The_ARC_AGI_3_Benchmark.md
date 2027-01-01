# How enabling two settings tripled our scores on the ARC-AGI-3 benchmark

**Source** OpenAI · 2026-07-29 · [original](https://openai.com/index/how-two-settings-tripled-our-arc-agi-3-scores) · OpenAI (Research)
**Difficulty** L2 · **Verdict** CORE
- **Source access**: `openai.com` returns **HTTP 403** to automated fetch (both the article path and `openai.com/index/`); the post list and publication date were recovered from `openai.com/news/rss.xml`, whose summary reads "How two API settings improved GPT-5.6 performance on ARC-AGI-3, boosting scores and efficiency by retaining reasoning and enabling compaction." The figures below (13.3% → 38.3%, ~6× fewer output tokens, the 175k-character truncation threshold) come from the 2026-08-08 daily-news extraction of the same post, **not** from a direct read of the body — per-game breakdowns, seed variance, and the exact wording of the recommendation are unverified.

## Summary

- OpenAI reports its own published ARC-AGI-3 score for GPT-5.6 was understated by roughly 3× because of two harness/API configuration choices, not because of model capability.
- Retaining reasoning items across turns and compacting history instead of truncating at a ~175k-character ceiling moved the score from 13.3% to 38.3% while cutting output tokens roughly 6×.
- The closing prescription is normative: benchmark harnesses should adopt production-aligned settings, and published agent scores should disclose them.

## Progression
Attaches to **AA-Attribution-Eval** — the line asking how much of a reported agent score belongs to the model and how much to everything around it — alongside [「Measuring Harness-Induced Belief Divergence in Multi-Step LLM Agents」](260705_Paper_Measuring_Harness_Induced_Belief_Divergence_Multi_Step_LLM_Agents.md) and [「What We Observe as LLM Behavior Can Be a Side-effect of Inference Backend」](260805_Paper_What_We_Observe_As_LLM_Behavior_Can_Be_A_Side_Effect_Of_Inference_Backend.md). Those members locate the confound at the scaffold, the tool layer, the patch format and the serving backend respectively; this is the line's **first member locating it at the context-management / API-setting layer**, and it carries the **largest single-factor effect size** in the line (≈3×). It is also the line's first **model-vendor-as-claimant** entry — the lab arguing that its *own* published number was too low and that eval harnesses should adopt its production defaults. The line is dense at 7 members but had **zero members at this layer**, so it enters as a bridge toward the context_memory compaction thread ([「Memory as a Controlled Process」](../context_memory/260715_Paper_Memory_As_A_Controlled_Process_Learned_Adaptive_Memory_Management_For_LLM_Agents.md)) rather than an incremental extension.

- **peer** [Measuring Harness-Induced Belief Divergence in Multi-Step LLM Agents](260705_Paper_Measuring_Harness_Induced_Belief_Divergence_Multi_Step_LLM_Agents.md) · 260705 · [What We Observe as LLM Behavior Can Be a Side-effect of Inference Backend](260805_Paper_What_We_Observe_As_LLM_Behavior_Can_Be_A_Side_Effect_Of_Inference_Backend.md) · 260805
- **see also** [Memory as a Controlled Process: Learned Adaptive Memory Management for LLM Agents](../context_memory/260715_Paper_Memory_As_A_Controlled_Process_Learned_Adaptive_Memory_Management_For_LLM_Agents.md) · 260715

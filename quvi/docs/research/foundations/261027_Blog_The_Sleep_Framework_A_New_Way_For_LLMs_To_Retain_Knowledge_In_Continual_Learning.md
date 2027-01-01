# The sleep framework: A new way for LLMs to retain knowledge in continual learning

**Source** Google Research · 2026-10-27 · [original](https://research.google/blog/the-sleep-framework-a-new-way-for-llms-to-retain-knowledge-in-continual-learning/) · Ali Behrouz, Vahab Mirrokni
**Difficulty** L4 · **Verdict** CORE

## Summary
- A deployed LLM alternates wake phases, which store input in fast short-term memory, with offline sleep phases that consolidate it into long-term parameters without catastrophic forgetting.
- Consolidation unlocks pre-allocated low-rank MoE experts and distils short-term memory into them via on-policy distillation and imitation RL, then resets the temporary parameters.
- A dreaming stage routes through random experts to generate synthetic samples, keeps the most useful by gradient-based selection and trains on them to improve reasoning.

## Progression
[「The next big breakthrough will be AIs learning on the job」(260626)](260626_Blog_The_Next_Big_Breakthrough_Will_Be_AIs_Learning_On_The_Job.md) named on-policy self-distillation and dreaming as the mechanism of on-the-job learning but left it a prescription; this post is a lab building both into one cycle, and it beats OPSD itself as a baseline on the math tasks. On the compile-offline side, [「Cartridges」(250606)](../context_memory/250606_Paper_Cartridges_Lightweight_General_Purpose_Long_Context_Representations_Via_Self_Study.md) trained a corpus into a cache by self-study, and here it is the baseline that forgets severely under continual translation. What changes hands is where consolidated knowledge goes: into pre-allocated low-rank experts that are unlocked at sleep time, so new capacity is opened rather than old weights overwritten, and the temporary memory is reset. The dreaming stage then manufactures its own samples and keeps them by gradient-based selection, which is one answer to the synthetic-data wall that [「Memory and Continual Learning: Engram」(260624)](../context_memory/260624_Blog_Memory_And_Continual_Learning_Engram_Dan_Biderman_Jessy_Lin.md) says every train-it-in method hits.

- **prev** [The next big breakthrough will be AIs learning on the job](260626_Blog_The_Next_Big_Breakthrough_Will_Be_AIs_Learning_On_The_Job.md) · 260626 — Dwarkesh prescribed on-policy self-distillation plus dreaming for on-the-job learning; Google ships both as a wake/sleep/dream cycle that consolidates into unlocked low-rank experts and beats OPSD as a baseline
- **prev** [Cartridges: Lightweight and general-purpose long context representations via self-study](../context_memory/250606_Paper_Cartridges_Lightweight_General_Purpose_Long_Context_Representations_Via_Self_Study.md) · 250606 — Cartridges compiles a corpus offline into a trained cache by self-study; the sleep framework names it as a baseline that forgets severely under continual translation and moves consolidation into pre-allocated experts
- **see also** [Memory and Continual Learning: Engram's Dan Biderman and Jessy Lin](../context_memory/260624_Blog_Memory_And_Continual_Learning_Engram_Dan_Biderman_Jessy_Lin.md) · 260624

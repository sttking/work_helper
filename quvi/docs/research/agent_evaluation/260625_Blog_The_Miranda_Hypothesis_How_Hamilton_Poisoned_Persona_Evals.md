# The Miranda Hypothesis: How Hamilton Poisoned Persona Evals

**Source** Jacob E. Thomas (Results Generation) — AI Engineer · 2026-06-25 · [original](https://youtu.be/IJXjTLPzvAU) · Jacob E. Thomas (Results Generation) — AI Engineer (conference talk)
**Difficulty** L4 · **Verdict** CORE

## Summary

- Persona benchmarks measure convincingness — fluency, personality consistency, register — and have no mechanism to detect whether the persona stays inside its documentary record.
- The Miranda Hypothesis: a figure's dominant cultural representation swamps their primary record in the training corpus, so the model emits a salience-weighted composite — and RLHF amplifies it.
- The fix belongs at the encounter, not the substrate: corpus-bounded, temporally anchored, expert-evaluated personas composed in the context window rather than fine-tuned into weights.

## Progression
This is a standalone critique that reframes an existing evaluation cluster rather than extending it. [PICon: A Multi-Turn Interrogation Framework for Evaluating Persona Agent Consistency](260326_PICon_Multi_Turn_Interrogation_Persona_Agent_Consistency.md) exemplifies exactly the eval family under attack — it measures internal/external/test-retest *consistency* of persona agents; the Miranda argument holds that consistency-and-convincingness targets, however rigorous, cannot catch a persona reasoning from knowledge its historical counterpart never possessed (a system can be perfectly self-consistent *and* fully anachronistic). The talk's architectural claim — that fine-tuning a persona is *worse* than context-window grounding because it dissolves the auditable document into parameters and triggers catastrophic forgetting — is the same mechanism empirically documented in [The Fine-Tuning Trap: Negative Transfer in PEFT for Sub-1B Mathematical Reasoning](../model_training/260605_The_Fine_Tuning_Trap_Negative_Transfer_PEFT_Sub_1B_Mathematical_Reasoning.md). And its "the model reasons over context; experts decide what is true; keep the documents intact" trust boundary is isomorphic to the expert-curation stance in [Encoding Your Domain Expert: The Context Layer Behind Spotify's Data Assistant](../nl2sql/260610_Blog_Encoding_Your_Domain_Expert_The_Context_Layer_Behind_Spotifys_Data_Assistant.md).

- **rival** [PICon: A Multi-Turn Interrogation Framework for Evaluating Persona Agent Consistency](260326_PICon_Multi_Turn_Interrogation_Persona_Agent_Consistency.md) · 260326 — PICon = consistency-target persona eval; Miranda argues consistency/convincingness can't detect anachronistic compositing — fidelity-to-record needed
- **empirical_backup** [The Fine-Tuning Trap: Evaluating Negative Transfer and the Role of PEFT in Sub-1B Mathematical Reasoning](../model_training/260605_The_Fine_Tuning_Trap_Negative_Transfer_PEFT_Sub_1B_Mathematical_Reasoning.md) · 260605
- **peer** [Persona Engineering: A Field Guide to AI Synthetic Personas — Ishan Anand, InsightSciences.ai](260729_Blog_Persona_Engineering_Field_Guide_AI_Synthetic_Personas_Ishan_Anand.md) · 260729
- **see also** [Encoding Your Domain Expert: The Context Layer Behind Spotify's Data Assistant](../nl2sql/260610_Blog_Encoding_Your_Domain_Expert_The_Context_Layer_Behind_Spotifys_Data_Assistant.md) · 260610

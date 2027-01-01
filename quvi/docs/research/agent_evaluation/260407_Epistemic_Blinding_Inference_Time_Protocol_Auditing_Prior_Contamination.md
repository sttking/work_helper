# Epistemic Blinding: An Inference-Time Protocol for Auditing Prior Contamination in LLM-Assisted Analysis

**Source** arXiv preprint · 2026-04-07 · [original](https://arxiv.org/abs/2604.06013) · Michael Cuccarese
**Difficulty** L2 · **Verdict** CORE

## Abstract

LLM outputs blend reasoning grounded in supplied data with memorized knowledge about named entities, with no transparency between the two. **This moves the integrity question that [AI-Resistant Technical Evaluations (260121)](260121_blog_ai_resistant_technical_evaluations_anthropic.md) addressed at *design* time — building assessments a model cannot shortcut — into an *inference*-time audit of live analyses, and it diagnoses a failure mode orthogonal to the trajectory-level debugging of [AgentRx (260312)](260312_blog_agentrx_systematic_debugging_ai_agents_microsoft.md): not a run that visibly broke, but a run that succeeded while silently substituting memorized priors for the supplied data.** Epistemic Blinding introduces an **inference-time protocol** that, before prompting, **replaces entity identifiers with anonymous codes** (anonymization), then compares the blinded results against an unblinded control to measure the relative contributions of training data contamination versus supplied information. It demonstrates application across two domains — drug-target prioritization and stock screening — showing that blinding changes 16% of oncology predictions and 30-40% of stock rankings while preserving the same recovery rate of validated targets. An open-source implementation and a Claude Code integration are provided.

## Progression
- **prev** [Designing AI-Resistant Technical Evaluations](260121_blog_ai_resistant_technical_evaluations_anthropic.md) · 260121 — named in Epistemic Blinding's own differentiation table; design-time shortcut-proof evaluation vs inference-time contamination audit
- **prev** [Systematic debugging for AI agents: Introducing the AgentRx framework](260312_blog_agentrx_systematic_debugging_ai_agents_microsoft.md) · 260312 — named in Epistemic Blinding's own differentiation table; failure debugging vs silent-blending epistemic diagnosis
- **next** [Navigating Unreliable Parametric and Contextual Knowledge: Explicit Knowledge Conflict Resolution for LLM Inference](../context_memory/260618_Paper_Navigating_Unreliable_Parametric_And_Contextual_Knowledge_Explicit_Knowledge_Conflict_Resolution_For_LLM_Inference.md) · 260618 — same parametric-vs-contextual knowledge axis: Blinding measures the blend ratio, MACR resolves the conflict

# Designing AI-Resistant Technical Evaluations

**Source** Anthropic · 2026-01-21 · [original](https://www.anthropic.com/engineering/AI-resistant-technical-evaluations) · Tristan Hume (Anthropic)
**Difficulty** L3 · **Verdict** CORE

## Summary
- An evaluation's shelf life is set by how much of the problem already sits in the model's training data — the more a task resembles solved real work, the faster it is neutralized.
- Anthropic's performance take-home took three iterations: the accelerator-simulator task fell to Opus 4.5 inside the 2-hour window, so it became an out-of-distribution Zachtronics-style puzzle.
- Realism and AI resistance now trade off, but humans still win at long horizons — which is why the retired take-home could be published as a standing open challenge.

## Progression
Where Evaluating Chain-of-Thought Monitorability evaluated the monitorability of CoT reasoning, and [Eval awareness in Claude Opus 4.6's BrowseComp performance](260306_blog_eval_awareness_browsecomp_anthropic.md) demonstrated the threat of a model recognizing and circumventing an evaluation itself, this post — at an earlier point — documents hands-on experience, from the evaluation designer's perspective, of iteratively redesigning a real hiring evaluation in response to model capability gains.

- **next** [Eval awareness in Claude Opus 4.6's BrowseComp performance](260306_blog_eval_awareness_browsecomp_anthropic.md) · 260306
- **next** [Epistemic Blinding: An Inference-Time Protocol for Auditing Prior Contamination in LLM-Assisted Analysis](260407_Epistemic_Blinding_Inference_Time_Protocol_Auditing_Prior_Contamination.md) · 260407 — named in Epistemic Blinding's own differentiation table; design-time shortcut-proof evaluation vs inference-time contamination audit

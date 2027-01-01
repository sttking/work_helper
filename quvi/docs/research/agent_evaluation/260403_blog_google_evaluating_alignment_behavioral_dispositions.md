# Evaluating alignment of behavioral dispositions in LLMs

**Source** Google Research · 2026-04-03 · [original](https://research.google/blog/evaluating-alignment-of-behavioral-dispositions-in-llms/) · Amir Taubenfeld, Zorik Gekhman, Lior Nezry (Google Research)
**Difficulty** L4 · **Verdict** CORE

## Summary

- Dispositions a model claims under self-report do not reliably transfer to behavior, so alignment has to be measured from what the model advises in realistic, open-ended scenarios.
- The method converts validated psychology instruments (IRI, ERQ) into LLM-generated, human-validated situational judgment tests, then scores 25 LLMs against human preference distributions.
- Directional alignment is near-perfect only under unanimous human consensus; all 25 models are distributionally overconfident, staying confident even at a 50-60% split of human opinion.

## Progression
If [「Evaluating Agents: Pattern-Specific Scorers」](250122_Evaluating_Agents_Pattern_Specific_Scorers.md) laid out an evaluation methodology for designing LLM-as-Judge and code-based scorers per agent pattern, this post extends that LLM-as-judge mapping to alignment evaluation — shifting the evaluation target from simple correctness grading to **behavioral disposition**. With a 5-step framework that converts a 50-year-validated psychology instrument (IRI·ERQ) into model tendency declarations → SJT (Situational Judgment Test) and compares 25 LLMs × 550 humans distributionally, it offers a direct critique of the practice of evaluating models by self-report alone. The key findings — distributional overconfidence (all models fail to express ambiguity) and the self-report ↔ behavior gap — reveal an axis that a single LLM-as-judge / majority-vote scorer misses.

- **prev** [Evaluating Agents: Pattern-Specific Scorers](250122_Evaluating_Agents_Pattern_Specific_Scorers.md) · 250122
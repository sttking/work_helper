# When Can You Ship on Offline Evals Alone?

**Source** Spotify · 2026-11-19 · [original](https://engineering.atspotify.com/2026/11/when-can-you-ship-on-offline-evals-alone) · Mårten Schultzberg
**Difficulty** L3 · **Verdict** CORE

## Summary
- Offline evals can replace A/B tests while bounding the risk of harming the online metric only under strong, hard-to-verify assumptions; A/B tests bound that risk by design.
- Measurement error hides a strong offline-online link (naive R² 24% vs. true 60%); ship/kill thresholds must tighten as that link weakens, and the middle goes to A/B.
- Pooled heterogeneous changes, LLM-judge bias that depends on the treatment arm, and drift after the gate stops A/B testing all break it; a random A/B audit pool keeps it checkable.

## Progression
This attaches to `AA-Eval-Methodology`, at the node where the eval stops being a lab instrument and becomes a gate in front of the product. Its own predecessor, [Better Experiments with LLM Evals — A funnel, not a fork](260518_blog_spotify_llm_evals_funnel_not_fork.md), placed the offline eval *before* the A/B test as a filter and said only that evals verify while experiments validate. This post asks the question that left open — under what conditions the filter may decide on its own — and answers it as a decision rule with three zones (ship, kill, send to A/B) whose thresholds tighten as the measured offline-online link weakens. Its correction for measurement error and its warning that judge bias can differ by treatment arm sit beside [the prediction-powered ranking paper](260603_Paper_Statistically_Reliable_LLM_Based_Ranking_Evaluation_Via_Prediction_Powered_Inference.md), which also corrects a judge's score statistically before anyone acts on it, but for a ranking rather than a ship decision.

- **prev** [Better Experiments with LLM Evals — A funnel, not a fork](260518_blog_spotify_llm_evals_funnel_not_fork.md) · 260518 — second Spotify post in the series (Schultzberg co-author): formalizes when the funnel's offline eval gate bounds online risk - measurement-error correction, arm-dependent judge bias, three-zone ship/kill/A-B gate, audit pool against drift
- **peer** [Statistically Reliable LLM-Based Ranking Evaluation via Prediction-Powered Inference](260603_Paper_Statistically_Reliable_LLM_Based_Ranking_Evaluation_Via_Prediction_Powered_Inference.md) · 260603

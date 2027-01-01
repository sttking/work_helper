# Better Experiments with LLM Evals — A funnel, not a fork

**Source** Spotify Engineering · 2026-05-18 · [original](https://engineering.atspotify.com/2026/5/better-experiments-with-llm-evals-a-funnel-not-a-fork) · Matilda Ankargren, Mårten Schultzberg (Spotify Engineering)
**Difficulty** L2 · **Verdict** CORE

## Summary

- Evals verify, experiments validate: an eval asks whether output meets quality criteria, an A/B test asks whether users respond as predicted — so eval is a prior gate in a funnel, not a substitute.
- Spotify's own baseline carries the argument: only ~12% of A/B tests ship positive, yet ~42% of launches are rolled back for secondary-metric regressions that no offline evaluation flagged.
- The funnel's third stage is calibration — score the A/B data with the judge itself, and treat a gap between the judge's preference and the user outcome as diagnostic gold rather than noise.

## Progression
This post sits on the same lineage as the observability → feedback → learning 3-layer model presented in [Agent observability needs feedback to power learning](260505_blog_agent_observability_needs_feedback_langchain.md), but its emphasis differs. Whereas the LangChain piece focuses on closing the agent learning loop by combining trace + user feedback, this Spotify piece makes explicit the **division of roles between experiment (A/B test) and eval** — eval is verification (meeting quality criteria), experiment is validation (verifying user response). This piece also presents the outer loop in which the judge's score **must be calibrated against online results**. It also **quantitatively discloses the success metrics of the golden-dataset + online-scoring production pattern itself (experiment ship rate, rollback rate)**.

- **prev** [Evaluating Agents: Pattern-Specific Scorers](250122_Evaluating_Agents_Pattern_Specific_Scorers.md) · 250122
- **prev** [Agent Evaluation Readiness Checklist](260327_blog_agent_evaluation_readiness_checklist_langchain.md) · 260327
- **prev** [Agent observability needs feedback to power learning](260505_blog_agent_observability_needs_feedback_langchain.md) · 260505
- **prev** [A Field Guide to Rapidly Improving AI Products](250324_blog_hamel_field_guide_rapidly_improving_ai_products.md) · 250324 — AA-Eval-Methodology: direction correction (260518 LATER; catalog had it as predecessor). Adds the online-outcome calibration loop the Field Guide lacks
- **next** [When Can You Ship on Offline Evals Alone?](261119_Blog_When_Can_You_Ship_On_Offline_Evals_Alone.md) · 261119 — second Spotify post in the series (Schultzberg co-author): formalizes when the funnel's offline eval gate bounds online risk - measurement-error correction, arm-dependent judge bias, three-zone ship/kill/A-B gate, audit pool against drift
- **peer** [How to evaluate LLMs before production](260825_Blog_How_To_Evaluate_LLMs_Before_Production.md) · 260825

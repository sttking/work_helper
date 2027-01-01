# How to evaluate LLMs before production

**Source** GitHub · 2026-08-25 · [original](https://github.blog/ai-and-ml/llms/how-to-evaluate-llms-before-production/) · Mariko Wakabayashi & Zixiao Chen (GitHub)
**Difficulty** L2 · **Verdict** KEEP

## Summary
- Evaluation should be designed backward from a product decision and its guardrails, not forward from a model's benchmark score.
- Offline evaluation is an integration test: rerun on every prompt/model/input change, one major variable at a time, against a versioned baseline.
- Production labels record workflow outcomes rather than truth, so they are signals requiring validation, not ground truth.

## Progression
This attaches to `AA-Eval-Methodology` (human error analysis → benchmark auditing → "evals are broken") and `AA-Judge-Reliability` (the judge as a production floor, not a substitute), with a secondary tie to `AA-Eval-Systematization`'s operational-maturity node. Nearest priors: [「An agent evaluation readiness checklist」](260327_blog_agent_evaluation_readiness_checklist_langchain.md) (inbound 16) and [「LLM Evals: A Funnel, Not a Fork」](260518_blog_spotify_llm_evals_funnel_not_fork.md) — offline eval as a prior gate in a funnel with the judge calibrated against online outcomes.

The claim-level delta is **domain instantiation only**: recall as a *safety constraint* because suppressing a real credential outweighs an extra alert, which is a conditioned reading of the existing guardrail-metric claim rather than a new one. This is roughly the 22nd GitHub Blog entry in the corpus and the org's eval installment after [「Validating agentic behavior」](260506_blog_github_validating_agentic_behavior.md) and 「Evaluating the Performance and Efficiency of the GitHub Copilot Agentic Harness Across Models and Tasks」 — a different (secret-scanning) team, but no thesis delta. Neighbourhood dense (16+ inbound on both anchor nodes); org-series ceiling and incremental-extension demotion both land on **KEEP**.

- **prev** [Do Automated Evals Work?](260711_Blog_Do_Automated_Evals_Work.md) · 260711 — automated-eval reliability prior cited in the body
- **peer** [Agent Evaluation Readiness Checklist](260327_blog_agent_evaluation_readiness_checklist_langchain.md) · 260327 · [Better Experiments with LLM Evals — A funnel, not a fork](260518_blog_spotify_llm_evals_funnel_not_fork.md) · 260518 · [Validating agentic behavior when "correct" isn't deterministic](260506_blog_github_validating_agentic_behavior.md) · 260506

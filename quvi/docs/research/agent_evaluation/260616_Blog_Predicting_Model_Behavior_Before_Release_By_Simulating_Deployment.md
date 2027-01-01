# Predicting model behavior before release by simulating deployment

**Source** OpenAI · 2026-06-16 · [original](https://openai.com/index/deployment-simulation/) · OpenAI (Research)
**Difficulty** L4 · **Verdict** CORE

## Summary
- Replaying real deployment conversation prefixes with a candidate model predicts post-release undesired-behavior rates at a median 1.5× multiplicative error.
- Because the context is deployment-like, models classify it as an evaluation 5.1% of the time versus ~100% for synthetic benchmark sets.
- The method extends to agentic rollouts once tool calls are simulated with repository state and a tool-response database.

## Progression
This attaches where the eval-as-a-model-selection-instrument line meets the simulation-as-measurement-instrument line. [「Deployment Decision Reliability: A Generalizability-Theory Framework for Sizing Long-Horizon Agent Evaluations」](260811_Paper_Deployment_Decision_Reliability_A_Generalizability_Theory_Framework_For_Sizing_Long_Horizon_Agent_Evaluations.md) asks how many samples make a deployment decision reliable; 「Evaluating Chain-of-Thought Monitorability」 is the same organization on a different object — the monitorability of reasoning rather than the prediction of deployment rates; [「One Frozen Simulator Is Not Enough: Simulator Collapse in Multi-Agent RL」](260812_Paper_One_Frozen_Simulator_Is_Not_Enough_Simulator_Collapse_In_Multi_Agent_RL.md) treats simulator fidelity as the failure mode.

The claim-level delta: the eval instrument is **built from real deployment traffic replayed forward**, producing **checkable pre-registered rate predictions** plus a quantified fidelity-versus-distribution-shift error split and the eval-awareness measurement that justifies it. None of the priors makes a pre-release frequency prediction at all. The methodology line is dense, but the production-traffic-replay-as-predictor spot was empty.

- **prev** [Eval awareness in Claude Opus 4.6's BrowseComp performance](260306_blog_eval_awareness_browsecomp_anthropic.md) · 260306 — eval-awareness documented on a benchmark, then measured as collapsing under deployment-like replayed context (5.1% vs ~100%)
- **rival** [From synthetic enterprise data evaluations to real Microsoft Copilot AI confidence](261030_Blog_From_Synthetic_Enterprise_Data_Evaluations_To_Real_Microsoft_Copilot_AI_Confidence.md) · 261030 — Opposite sources for an enterprise eval set: OpenAI replays real deployment traffic, Copilot synthesizes whole tenants because customer data cannot be used
- **peer** [Deployment Decision Reliability: A Generalizability-Theory Framework for Sizing Long-Horizon Agent Evaluations](260811_Paper_Deployment_Decision_Reliability_A_Generalizability_Theory_Framework_For_Sizing_Long_Horizon_Agent_Evaluations.md) · 260811 · 251219 · [One Frozen Simulator Is Not Enough: Simulator Collapse in Multi-Agent RL](260812_Paper_One_Frozen_Simulator_Is_Not_Enough_Simulator_Collapse_In_Multi_Agent_RL.md) · 260812

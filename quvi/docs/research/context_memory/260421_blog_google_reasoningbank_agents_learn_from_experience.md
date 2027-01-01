# ReasoningBank: Enabling agents to learn from experience

**Source** Google Research · 2026-04-21 · [original](https://research.google/blog/reasoningbank-enabling-agents-to-learn-from-experience/) · Jun Yan and Chen-Yu Lee, Research Scientists, **Google Cloud** (posted on the Google Research blog)
**Difficulty** L3 · **Verdict** CORE
- **Underlying paper**: "**ReasoningBank: Scaling Agent Self-Evolving with Reasoning Memory**" — an **ICLR** paper; code released on GitHub. The blog credits a 17-person team led by Siru Ouyang.

## Summary
- ReasoningBank is an agent memory that distills transferable strategies from both successes and failures, so a deployed agent keeps improving without retraining.
- Prior memory stores kept exhaustive action records or successful workflows; the delta here is counterfactual signal — preventative lessons mined from the agent's own failed trajectories.
- Memory-aware test-time scaling compounds with it in both directions, lifting WebArena success +8.3% and SWE-Bench-Verified +4.6% over memory-free agents.

## Progression
This post is the latest item in the agent memory progression line, complementary to [Storage Is Not Memory: A Retrieval-Centered Architecture for Agent Recall](260506_Storage_Is_Not_Memory_Retrieval_Centered_Architecture_For_Agent_Recall.md) proposing a retrieval-centered architecture. Rather than storage itself, ReasoningBank focuses on **what to extract and store** — in particular, the counterfactual signal that extracts preventative lessons from failure trajectories. Also, whereas 「Tuning Deep Agents to Work Well with Different Models」 dealt with model-agnostic agent operation, this post extends the self-learning layer of deep agents with a model-agnostic memory layer.

- **prev** [Designing synthetic datasets for the real world: Mechanism design and reasoning from first principles](../model_training/260416_blog_google_simula_synthetic_datasets_first_principles.md) · 260416
- **next** [Validating agentic behavior when "correct" isn't deterministic](../agent_evaluation/260506_blog_github_validating_agentic_behavior.md) · 260506
- **next** [Storage Is Not Memory: A Retrieval-Centered Architecture for Agent Recall](260506_Storage_Is_Not_Memory_Retrieval_Centered_Architecture_For_Agent_Recall.md) · 260506
- **next** [Memory and dreaming for self-learning agents](260508_Blog_Memory_And_Dreaming_For_Self_Learning_Agents.md) · 260508 — distilling reusable memory from trajectories, moved out-of-band and above the individual agent
- **next** [Are Self-Evolving Agents Continual Learners?](261019_Paper_Are_Self_Evolving_Agents_Continual_Learners.md) · 261019 — one of the three methods tested: similarity retrieval localizes updates across domains but still pulls foreign memories and collides when similar queries need conflicting workflows
- **rival** [Retrospective Harness Optimization: Improving LLM Agents via Self-Preference over Trajectory Rollouts](../agent_engineering/260604_Paper_Retrospective_Harness_Optimization_Improving_LLM_Agents_Self_Preference_Trajectory_Rollouts.md) · 260604 — Fixing the harness vs distilling memory

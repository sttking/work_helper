# We Need An Ecosystem in AI, And Every Company Can Win A Place In It

**Source** No Priors x Latent Space (Satya Nadella / Microsoft) · 2026-06-04 · [original](https://youtu.be/RQE8OS392dU) · No Priors (Sarah Guo & Elad Gil) × Latent Space (swyx) — guest Satya Nadella (Chairman & CEO, Microsoft); Microsoft Build crossover
**Difficulty** L2 · **Verdict** KEEP

## Summary
- The frame is an ecosystem play, not a single model or platform: a platform's worth is the value created *around* it, not captured *in* it.
- A company's private evals are now its biggest IP, because public evals "can all be maxed" — the harness, context and tools around a model are the real asset.
- The acid test for control: "you have a private eval, you're on model A; can you switch to model B and still climb?"

## Progression
This is the enterprise-CEO articulation of the collection's **harness + evals + model-portability** thesis. Its "private eval + a hill-climbing scaffold you can swap models under" is the boardroom form of [「Better Harness: A Recipe for Harness Hill-Climbing with Evals」](../agent_engineering/260408_blog_better_harness_hill_climbing_evals.md), which operationalizes exactly this — tag evals by behavior, split Optimization/Holdout, and verify a harness change *generalizes* rather than overfits — the concrete method behind Nadella's "can you switch model A→B and still climb?" control test. That control test is itself the strategic payoff of 「Stop Comparing LLM Agents Without Disclosing the Harness」: if the harness is the binding constraint on performance, then *owning* the harness + evals + context (and keeping it model-portable) is where durable advantage lives. And the "value is created *around* the platform, not captured *in* it — every company builds its own intelligence layer" ethos is the platform-incumbent's answer to 「The Model Is the Product」: rather than the model capturing all value, Nadella bets the enablement layer (harness/evals/data) lets thousands of companies capture their own.

- **peer** [Better Harness: A Recipe for Harness Hill-Climbing with Evals](../agent_engineering/260408_blog_better_harness_hill_climbing_evals.md) · 260408
- **see also** [Semantic Layer vs. Text-to-SQL: 2026 Benchmark Update](../nl2sql/260407_Blog_Semantic_Layer_Vs_Text_To_Sql_2026_Benchmark_Update.md) · 260407

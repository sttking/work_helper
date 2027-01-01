# How Inference Compute Shapes Frontier LLM Evaluation

**Source** arXiv preprint · 2026-06-16 · [original](https://arxiv.org/abs/2606.17930) · Jessica McFadyen, Ole Jorgensen, Harry Coppock, Kevin Wei, Cozmin Ududec — the **UK AI Security Institute (AISI)**. The byline carries no affiliation line, but the body is unambiguous: it reports on evaluations AISI ran, including a frontier checkpoint "Anthropic provided to the UK AI Security Institute (AISI) for evaluation." This is a **government evaluator** arguing that benchmark protocols understate frontier capability — worth knowing before reading the safety/policy framing of its conclusion.
**Difficulty** L3 · **Verdict** CORE

## Abstract

As AI evaluation shifts toward hard tasks that benefit from long trajectories mixing tool use and iterative problem solving, performance becomes increasingly sensitive to the amount and allocation of compute available at test time ("inference compute"). Yet many benchmarks still report scores at a single restricted budget, so a low score may reflect the evaluation setup rather than the model's actual capability. To test this, the authors evaluate up to 12 frontier models on 7 challenging benchmarks spanning software engineering·mathematics·medicine·cybersecurity. In a controlled setup, they combine three simple inference-scaling interventions — a larger token budget, context compaction, and repeated submission — guided either by the model itself or by minimal correctness feedback. They obtain three key results: (1) a large token budget substantially boosts performance across multiple domains, (2) fixed-budget evaluation increasingly *underestimates* frontier capability as models improve, (3) which inference-scaling method is most effective varies by benchmark. They conclude that benchmark scores are protocol-dependent and that capability should be reported as a function of inference-time compute.

## Progression
- **peer** [Two Calls, Two Moments, and the Vote-Accuracy Curve of Repeated LLM Inference](260505_Two_Calls_Two_Moments_Vote_Accuracy_Curve_Repeated_LLM_Inference.md) · 260505

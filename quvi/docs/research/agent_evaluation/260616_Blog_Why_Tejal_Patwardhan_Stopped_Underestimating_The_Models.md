# Why Tejal Patwardhan stopped underestimating the models - Episode 21

**Source** OpenAI (podcast) · 2026-06-16 · [original](https://www.youtube.com/watch?v=CFqjjKp9Y-Q) · OpenAI (podcast; host Andrew Mayne, guest Tejal Patwardhan — research lead, OpenAI Frontier Evals team)
**Difficulty** L3 · **Verdict** KEEP

## Summary
- Capability overhang is why evals matter: models become capable of things long before people adopt them, so the job is to measure and publish the slope.
- Old benchmarks broke two ways — saturation, and benchmaxxing that spends the compute budget looking good on an eval rather than being generally useful.
- The next frontier is real-world ambiguity and the physical world, where "pain is the moat": logistics becomes the bottleneck on measuring capability at all.

## Progression
This is the **frontier-lab's own account** of the benchmark-validity crisis the collection has been tracking from the outside. It confirms and gives the origin story behind 「Why SWE-bench Verified No Longer Measures Frontier」: Patwardhan explains *why* SWE-bench Verified was built (half of SWE-bench's problems were broken/underspecified) and now reports it saturating from the inside. Her "what makes a good benchmark — realistic, unsaturated, robust-beyond-accuracy" is the practitioner-lab twin of the benchmark-design criteria the line already holds (task quality · distributional diversity · model headroom · thesis-as-goalpost); her "half of public benchmarks are broken/erroneous" is exactly the problem [「Automated Benchmark Auditing for AI Agents and Large Language Models」](260525_Automated_Benchmark_Auditing_For_AI_Agents_And_Large_Language_Models.md) automates the detection of. Her split of memorization vs reward-hacking (with hack-resistant eval design + capability elicitation) is the disposition 「Do Coding Agents Deceive Us? Detecting and Preventing Cheating via Capped Evaluation with Randomized Tests」 operationalizes.

- **empirical_backup** [Automated Benchmark Auditing for AI Agents and Large Language Models](260525_Automated_Benchmark_Auditing_For_AI_Agents_And_Large_Language_Models.md) · 260525

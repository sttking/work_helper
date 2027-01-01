# When Context Hurts: The Crossover Effect of Knowledge Transfer on Multi-Agent Design Exploration

**Source** arXiv preprint · 2026-05-05 · [original](https://arxiv.org/abs/2605.04361) · Saranyan Vigraham (**Meta**)
**Difficulty** L3 · **Verdict** CORE

## Abstract

The conventional wisdom of agent orchestration is "more context is better." The authors test this convention in multi-agent software design with 10 tasks × 7 context-injection conditions × 2,700+ runs. The result is a **crossover effect** — the same artifact type improves design exploration up to 20× in tradeoff coverage on some tasks but degrades it by up to 46% on others. On some tasks, an irrelevant document performs as well as, or better than, every relevant artifact. The direction is predicted by a single measurable variable — context-free baseline exploration — with Pearson r = -0.82 (p < 0.001). Manipulating convergence pressure through prompt design reveals two regimes: natural convergence arising from a training data prior responds to artifact disruption, while induced convergence arising from explicit instruction does not. Conclusion: context injection should be conditional, not universal, and a single no-context trial is a cheap diagnostic for predicting whether an artifact will help or hurt.

⚠️ **The sign of the correlation, stated plainly**: *lower* baseline → *larger positive* artifact effect. "When baseline is near zero, agents converge on a default solution and **context disrupts this convergence** [helps]. When baseline is moderate to high, agents are already exploring and **context anchors them** to a specific framing [hurts]." Below baseline ≈0.1 artifacts give massive gains; above ≈0.3 the best artifact gives marginal gains; **above ≈0.5 no artifact helps**.

⚠️ **The scope condition is load-bearing and the author states it explicitly.** This is about *design* (divergent work), and the paper is careful that it "**do[es] not contradict the well-established finding that context improves code generation**… Code generation is primarily a **recall** task… Design is primarily an **exploration** task." Limitation 4 goes further: the crossover "**likely does not apply to implementation tasks, debugging, or code review where context is informative rather than anchoring**." Any transfer of this result to a recall-shaped task is against the paper's own stated boundary.

## Progression

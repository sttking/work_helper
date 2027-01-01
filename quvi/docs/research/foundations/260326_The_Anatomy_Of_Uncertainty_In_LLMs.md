# The Anatomy of Uncertainty in LLMs

**Source** arXiv · 2026-03-26 · [original](https://arxiv.org/abs/2603.24967) · Aditya Taparia, Ransalu Senanayake, Kowshik Thopalli, Vivek Narayanaswamy
**Difficulty** L2 · **Verdict** CORE

## Abstract
Understanding why an LLM is uncertain about its responses is important for trustworthy deployment.
**On the AF(paper)-13 progression, this is an extension of [Why Language Models Hallucinate (250904)](250904_Why_Language_Models_Hallucinate.md), which proved the inevitability of hallucination — an approach that decomposes uncertainty into three semantic components in order to pinpoint the direction of intervention.**
Current approaches that provide a single uncertainty score or rely on the classical aleatoric-epistemic dichotomy fail to provide actionable insight for improving generative models. Recent work has likewise shown that such methods are insufficient for understanding LLM uncertainty. This work proposes a framework that decomposes LLM uncertainty into three semantic components: (i) input ambiguity arising from ambiguous prompts, (ii) knowledge gaps due to insufficient parametric evidence, and (iii) decoding randomness stemming from stochastic sampling. Through experiments, it shows that the dominant share of these components varies with model size and task. This framework provides a better understanding for auditing LLM reliability and detecting hallucination, opening a path toward targeted intervention and more trustworthy systems.

## Progression
- **prev** [Why Language Models Hallucinate](250904_Why_Language_Models_Hallucinate.md) · 250904
- **prev** [Terence Tao – Kepler, Newton, and the true nature of mathematical discovery](260320_Blog_Terence_Tao_Kepler_Newton_True_Nature_Mathematical_Discovery.md) · 260320
- **next** [Michael Nielsen – How science actually progresses](260407_Blog_Michael_Nielsen_How_Science_Actually_Progresses.md) · 260407
- **see also** [What's Next After RLHF? — Diogo Almeida, TypeSafe AI](260731_Blog_Whats_Next_After_RLHF_Diogo_Almeida.md) · 260731

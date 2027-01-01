# Two Calls, Two Moments, and the Vote-Accuracy Curve of Repeated LLM Inference

**Source** arXiv preprint · 2026-05-05 · [original](https://arxiv.org/abs/2605.03379) · Yi Liu
**Difficulty** L2 · **Verdict** CORE

## Abstract

To increase test-time computation, the practice of repeatedly calling an LLM with the same query and taking a majority vote is widely used, but the theoretical basis for "how many calls are enough" is thin.
**If [RPRA(260414)](260414_RPRA_Predicting_LLM_Judge_Efficient_Inference.md) saved calls by having the model *predict* an external LLM judge's score, this paper quantifies the upstream question — how does the accuracy of repeated-call voting change with the number of calls — in terms of the moments of the latent success probability — a 3-vote closed-form solution (max width 1/8).**
This paper analyzes the voting accuracy of repeated sampling — under a **conditional-i.i.d. call model** — in terms of the moments of the latent success probability. Key observation: a single labeled call identifies only the mean, while two labeled calls identify the second moment and hence the **same-example correctness correlation, which is what separates *stable errors* from *recoverable call-level randomness***. The paper's framing sentence is that **consistency is not correctness**: repeated calls may agree because the system reliably solves an example, or because it reliably makes the same mistake.

From those two moments every fixed majority-vote budget gets a **sharp** distribution-free interval. The technical reduction is that the infinite-dimensional moment problem has **three-atom extremizers and quadratic dual certificates** at every finite budget, so the bounds are **exact rather than discretized or parametric**. Three votes — the first useful budget — has a closed form, width at most **1/8**, and a **certified-improvement criterion**. The infinite-vote endpoint is also sharply bounded but stays **threshold-sensitive, because it depends on the latent mass near q = 1/2** — not on the mean. Two parametric point completions (**maximum-entropy** and **Latent-difficulty Gaussian-probit, LDGP**) summarize the residual ambiguity, with their assumptions kept separate from the distribution-free certificate. Experiments on QNLI·QQP show empirical three- and five-vote accuracies land inside the projected two-call regions, and that **temperature changes and randomized model mixtures create voting gains that are not ordered by one-call accuracy**.

## Progression
- **prev** [RPRA: Predicting an LLM-Judge for Efficient but Performant Inference](260414_RPRA_Predicting_LLM_Judge_Efficient_Inference.md) · 260414
- **peer** [How Inference Compute Shapes Frontier LLM Evaluation](260616_Paper_How_Inference_Compute_Shapes_Frontier_LLM_Evaluation.md) · 260616
- **theoretical_motivation** [Beam Search, Self-Consistency, and the Limits of Inference-Time Scaling for Grammar-Constrained Text-to-SQL in Small Language Models](../nl2sql/260826_Paper_Beam_Search_Self_Consistency_And_The_Limits_Of_Inference_Time_Scaling_For_Grammar_Constrained_Text_To_SQL.md) · 260826

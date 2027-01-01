# Replacing Training with Memory: Listwise Selection for Text-to-SQL

**Source** Findings of EMNLP 2026 · 2026-09-01 · [original](https://arxiv.org/abs/2609.00834) · Yeonseok Jeong, Soyoung Yoon, Seongjun Lee, Seung-won Hwang (Seoul National University)
**Difficulty** L2 · **Verdict** CORE

## Abstract

Generate-execute-select Text-to-SQL pipelines produce several candidate queries and then pick one, and listwise selectors — which compare candidates jointly — have become the standard picker. Fine-tuning such a selector is expensive, so MaP-SQL replaces the two objectives that fine-tuning normally supplies with inference-time machinery. First, instead of learning selection behaviour into weights, it builds reusable structured memories distilled from training data that record how natural language maps onto schema elements, SQL operations, and expected outputs; at query time the retrieved memories serve as explicit decision criteria for the listwise comparison. Second, to counter the positional bias listwise scoring inherits from prompt ordering, it aggregates rankings over multiple input permutations, holding inference cost down by pruning with execution results and pointwise scores. On BIRD-dev, using the same candidate sets, it beats the previous state-of-the-art selector-based method R^3-SQL by 2.02 execution-accuracy points on average with 2.92x fewer tokens, and reports more stable selection with fewer unnecessary comparisons than existing methods.

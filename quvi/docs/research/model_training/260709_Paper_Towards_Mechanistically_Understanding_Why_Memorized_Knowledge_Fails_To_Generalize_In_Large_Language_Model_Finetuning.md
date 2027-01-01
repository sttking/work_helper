# Towards Mechanistically Understanding Why Memorized Knowledge Fails to Generalize in Large Language Model Finetuning

**Source** arXiv preprint · 2026-07-09 · [original](https://arxiv.org/abs/2607.08393) · Lu Dai, Ziyang Rao, Yili Wang, Hanqing Wang, Hao Liu, Hui Xiong (affiliations not listed on the arXiv abstract page)
**Difficulty** L3 · **Verdict** CORE
- **Source access**: arXiv abstract page only (no PDF read). The self-patching procedure's implementation, the models and domains used, the definition of the oracle headroom, and the heuristic strategy's mechanics are **unverified**.

## Abstract

Fine-tuning to **inject new knowledge** fails in a specific, reproducible way: the model memorizes the new facts quickly but does not use them for downstream reasoning. The authors formalize this as the **Knowing–Using Gap**, characterized by two measurable signatures — an **accuracy gap** between recall and application, and a **temporal lag** between when memorization happens during training and when (if ever) generalization does. To explain it they introduce **self-patching**, an intervention that identifies activation locations where *relocating* a representation substantially improves failed generalization cases. The results support a **knowledge-circuit misalignment hypothesis**: memorized representations **can exist internally but may not be routed to computation-effective layers**. A simple heuristic strategy built on this diagnostic recovers **58–75% of the oracle headroom** on generalization failures, and the finding is checked cross-domain.

## Progression
- **prev** [Why Supervised Fine-Tuning Fails to Learn: A Systematic Study of Incomplete Learning in Large Language Models](260411_Why_SFT_Fails_To_Learn_Incomplete_Learning.md) · 260411 — Behavior-level SFT failure taxonomy given a mechanistic locus: representation present but mis-routed
- **peer** [A Mechanistic Investigation of Supervised Fine Tuning](260512_Paper_Mechanistic_Investigation_Supervised_Fine_Tuning.md) · 260512 · [Empty shelves or lost keys? Recall is the bottleneck for parametric factuality](../context_memory/260812_Blog_Empty_Shelves_Or_Lost_Keys_Recall_Is_The_Bottleneck_For_Parametric_Factuality.md) · 260812

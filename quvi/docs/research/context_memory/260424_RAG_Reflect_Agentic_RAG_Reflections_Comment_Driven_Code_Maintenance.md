# RAG-Reflect: Agentic Retrieval-Augmented Generation with Reflections for Comment-Driven Code Maintenance on Stack Overflow

**Source** arXiv preprint · 2026-04-24 · [original](https://arxiv.org/abs/2604.22217) · Mehedi Hasan Shanto, Muhammad Asaduzzaman, Alioune Ngom
**Difficulty** L2 · **Verdict** CORE

## Abstract

On online programming platforms like Stack Overflow, user comments are central to keeping shared code examples accurate and up to date. However, many comments are expressions of thanks or clarification, and only some are actionable issues that actually drive a meaningful edit. This paper proposes RAG-Reflect, which applies agentic AI principles to software maintenance — achieving fine-tuned-level valid comment-edit prediction (VCP) performance without task-specific training. RAG-Reflect is a modular framework that combines retrieval-augmented reasoning and self-reflection on top of an LLM, operating as a 3-stage runtime workflow after a one-time pattern analysis — (1) retrieving contextual examples, (2) reasoning about comment-edit causality, (3) self-reflecting with pre-established rules. On the SOUP benchmark it achieves Precision 0.81, Recall 0.74, and F1 0.78, surpassing traditional baselines (Logistic Regression, XGBoost, prompting variants) and approaching the fine-tuned model (F1 0.773).

Three things the abstract leaves out. (a) ⚠️ **Those figures are the *valid* class only.** Table 3 reports both classes separately because the task is asymmetric and ~1:3 imbalanced; RAG-Reflect's invalid-class numbers are P 0.92 / R 0.95 / **F1 0.94**. (b) ⚠️ **The margin over the fine-tuned model is a rounding artifact**: 0.777 vs 0.773 = **+0.004 F1**, with **identical recall (0.74)** and the entire gap coming from precision 0.81 vs 0.80. The conclusion words it as "slightly surpassing SOUP while offering more stable behavior." (c) The paper covers **both SOUP tasks** — VCP *and* **Automatic Post Update (APU)** — and the APU results are much weaker (Exact Match **9.3%**, BLEU-4 0.71).

**VCP's definition has three clauses, not one**: a comment–edit pair is valid iff (i) the comment is relevant to the answer, (ii) it identifies a real issue or improvement, **and (iii) the edit directly addresses that comment without introducing unrelated changes**. Authors are at University of Windsor / Queen's; the paper is formatted for TOSEM.

## Progression
- **next** [Not All RAGs Are Created Equal: A Component-Wise Empirical Study for Software Engineering Tasks](260514_Paper_Not_All_RAGs_Are_Created_Equal_Component_Wise_Empirical_Study_Software_Engineering.md) · 260514

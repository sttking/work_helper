# Deep Learning is Not So Mysterious or Different

**Source** arXiv preprint · 2025-03-03 · [original](https://arxiv.org/abs/2503.02113) · Andrew Gordon Wilson (New York University)
**Difficulty** L3 · **Verdict** CORE

## Abstract
Deep neural networks are often treated as defying conventional notions of generalization, with **benign overfitting, double descent, and the success of overparametrization** cited as anomalies. This paper argues those phenomena are **neither distinct to neural networks nor particularly mysterious**, and can be intuitively understood and rigorously characterized with long-standing frameworks such as **PAC-Bayes** and countable-hypothesis bounds. The unifying principle is **soft inductive biases**: rather than restricting the hypothesis space to avoid overfitting, embrace a flexible space with a *soft preference* for simpler solutions consistent with the data — a principle encodable in many model classes. Deep learning is nonetheless *relatively* distinct in other respects: representation learning, phenomena like mode connectivity, and its relative universality.

## Progression
- **prev** [Deep Double Descent: Where Bigger Models and More Data Can Hurt](191204_Deep_Double_Descent.md) · 191204 — 250303 subsumes double descent under flat-minima volume + compressibility, denying it needs a neural-net-specific mechanism (EMC)
- **prev** [Understanding deep learning requires rethinking generalization](161110_Understanding_Deep_Learning_Requires_Rethinking_Generalization.md) · 161110 — 250303 answers 161110's random-label mystery: PAC-Bayes with a correctly computed compression term is non-vacuous, soft inductive bias selects the generalizing solution
- **prev** [Grokking: Generalization Beyond Overfitting on Small Algorithmic Datasets](220106_Grokking_Generalization_Beyond_Overfitting.md) · 220106 — 250303 folds grokking's delayed generalization into the same non-anomalous soft-inductive-bias account

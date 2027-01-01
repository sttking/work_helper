# Deep Double Descent: Where Bigger Models and More Data Hurt

**Source** ICLR 2020 · 2019-12-04 · [original](https://arxiv.org/abs/1912.02292) · Preetum Nakkiran, Gal Kaplun, Yamini Bansal, Tristan Yang, Boaz Barak (Harvard University), Ilya Sutskever (OpenAI)
**Difficulty** L4 · **Verdict** CORE

## Abstract
Systematically documents the **double descent** phenomenon that arises simultaneously along three axes: model size, training epochs, and amount of data. Finds that once the classical bias-variance tradeoff's U-shaped curve crosses the interpolation threshold (the point at which the training data is fit perfectly), performance improves again. Introduces the concept of **Effective Model Complexity (EMC)** to give a unified explanation of model-wise, epoch-wise, and sample-wise double descent. Includes the counterintuitive result that performance can actually degrade even when the data is increased 4x.

## Progression
- **prev** [Understanding deep learning requires rethinking generalization](161110_Understanding_Deep_Learning_Requires_Rethinking_Generalization.md) · 161110
- **next** [Deep Learning is Not So Mysterious or Different](250303_Paper_Deep_Learning_Is_Not_So_Mysterious_Or_Different.md) · 250303 — 250303 subsumes double descent under flat-minima volume + compressibility, denying it needs a neural-net-specific mechanism (EMC)
- **next** [Grokking: Generalization Beyond Overfitting on Small Algorithmic Datasets](220106_Grokking_Generalization_Beyond_Overfitting.md) · 220106

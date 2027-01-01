# The Lottery Ticket Hypothesis: Finding Sparse, Trainable Neural Networks

**Source** ICLR 2019 (Best Paper) · 2018-03-09 · [original](https://arxiv.org/abs/1803.03635) · Jonathan Frankle, **Michael Carbin** (MIT CSAIL) — *this doc previously misspelled the second author as "Carlin"*
**Difficulty** L4 · **Verdict** CORE

## Abstract

This paper proposes the **Lottery Ticket Hypothesis**: within a dense neural network there exists an **independently trainable sparse subnetwork (a winning ticket)**, and training that subnetwork from its original initial weights can achieve accuracy equal to or better than the original dense network in fewer iterations. Winning tickets are found via iterative magnitude pruning, consistently at **10-20% (or less) of the original network size** — and they *exceed* the dense network on both accuracy and training time, rather than merely matching it. This finding offers a new perspective on why **over-parameterization** of neural networks is essential to training, and has had a major influence on research in model compression and efficient training.

## Progression
- **prev** [Dropout: A Simple Way to Prevent Neural Networks from Overfitting](140101_Dropout_A_Simple_Way_To_Prevent_Neural_Networks_From_Overfitting.md) · 140101
- **prev** [Deep learning](150528_Deep_Learning.md) · 150528
- **prev** [Deep Residual Learning for Image Recognition](151210_Deep_Residual_Learning_For_Image_Recognition.md) · 151210
- **prev** [Approximation by Superpositions of a Sigmoidal Function](891201_Approximation_By_Superpositions_Of_A_Sigmoidal_Function.md) · 891201
- **next** [The Hardware Lottery](200914_The_Hardware_Lottery.md) · 200914

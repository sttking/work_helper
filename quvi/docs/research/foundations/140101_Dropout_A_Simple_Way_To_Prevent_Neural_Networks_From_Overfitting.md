# Dropout: A Simple Way to Prevent Neural Networks from Overfitting

**Source** JMLR · 2014-01-01 · [original](https://jmlr.org/papers/v15/srivastava14a.html) · Nitish Srivastava, Geoffrey Hinton, Alex Krizhevsky, Ilya Sutskever, Ruslan Salakhutdinov (University of Toronto)
**Difficulty** L4 · **Verdict** CORE

## Abstract

Proposes **Dropout**, a regularization technique that stochastically drops units of a neural network during training to prevent overfitting. ⚠️ *Convention corrected*: in this paper **`p` is the probability of RETAINING a unit** — a unit is dropped with probability `1−p`. This doc previously said units are "deactivated with probability p" while elsewhere calling p the keep probability; only the latter matches the paper. At test time the weights are scaled by p to approximate an ensemble of exponentially many thinned networks. Achieves SOTA across diverse domains including vision, speech recognition, document classification, and computational biology.

## Progression
- **prev** [ImageNet Classification with Deep Convolutional Neural Networks](120101_ImageNet_Classification_With_Deep_Convolutional_Neural_Networks.md) · 120101
- **next** [Batch Normalization: Accelerating Deep Network Training by Reducing Internal Covariate Shift](150211_Batch_Normalization_Accelerating_Deep_Network_Training.md) · 150211
- **next** [Distilling the Knowledge in a Neural Network](150309_Distilling_The_Knowledge_In_A_Neural_Network.md) · 150309
- **next** [Understanding deep learning requires rethinking generalization](161110_Understanding_Deep_Learning_Requires_Rethinking_Generalization.md) · 161110
- **next** [Outrageously Large Neural Networks: The Sparsely-Gated Mixture-of-Experts Layer](170123_Outrageously_Large_Neural_Networks_Sparsely_Gated_MoE.md) · 170123
- **next** [The Lottery Ticket Hypothesis: Finding Sparse, Trainable Neural Networks](180309_The_Lottery_Ticket_Hypothesis.md) · 180309

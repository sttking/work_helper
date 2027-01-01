# Batch Normalization: Accelerating Deep Network Training by Reducing Internal Covariate Shift

**Source** ICML 2015 · 2015-02-11 · [original](https://arxiv.org/abs/1502.03167) · Sergey Ioffe, Christian Szegedy (Google)
**Difficulty** L3 · **Verdict** CORE

## Abstract

Solves a fundamental problem of deep network training: the phenomenon whereby **the input distribution of each layer continually shifts** as the parameters of previous layers change during training — which the paper names "internal covariate shift." **Batch normalization** addresses this by normalizing each layer's inputs within a mini-batch. This makes it possible to (1) use a **much higher learning rate**, (2) **greatly reduce sensitivity to initialization**, and (3) substitute for dropout by **acting as a regularizer**. On ImageNet classification it "achieves the same accuracy with **14 times fewer training steps**, and beats the original model by a significant margin"; an ensemble reaches **4.9% top-5 validation error (4.8% test)**, "**exceeding the accuracy of human raters**". Cited more than 50,000 times, it has become one of the most fundamental techniques in deep learning.

## Progression
- **prev** [Dropout: A Simple Way to Prevent Neural Networks from Overfitting](140101_Dropout_A_Simple_Way_To_Prevent_Neural_Networks_From_Overfitting.md) · 140101
- **prev** [Going Deeper with Convolutions](140917_Going_Deeper_With_Convolutions.md) · 140917
- **next** [Layer Normalization](160721_Layer_Normalization.md) · 160721

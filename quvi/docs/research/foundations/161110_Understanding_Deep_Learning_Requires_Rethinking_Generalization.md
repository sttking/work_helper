# Understanding deep learning requires rethinking generalization

**Source** ICLR 2017 (Best Paper) · 2016-11-10 · [original](https://arxiv.org/abs/1611.03530) · Chiyuan Zhang (MIT), Samy Bengio (Google Brain), Moritz Hardt (Google Brain), Benjamin Recht (UC Berkeley), Oriol Vinyals (Google DeepMind)
**Difficulty** L4 · **Verdict** CORE

## Abstract
A paper that proves, through systematic experiments, that classical statistical learning theory cannot explain why large neural networks generalize well in practice. It shows that CIFAR-10/ImageNet-scale CNNs can perfectly fit (training error 0) even **completely random labels**, exposing the limits of existing generalization theory (VC dimension, Rademacher complexity). It empirically demonstrates that explicit regularization such as dropout, weight decay, and batch normalization is neither a necessary nor a sufficient condition for generalization, and theoretically proves that a **two-layer ReLU network with 2n + d weights** can represent any function on a sample of n points in d dimensions (finite sample expressivity). *(This doc previously said "2p parameters" here while its own methodology summary said 2n + d — the latter is Theorem 1.)*

## Progression
- **prev** [Dropout: A Simple Way to Prevent Neural Networks from Overfitting](140101_Dropout_A_Simple_Way_To_Prevent_Neural_Networks_From_Overfitting.md) · 140101
- **next** [Neural Tangent Kernel: Convergence and Generalization in Neural Networks](180620_Neural_Tangent_Kernel.md) · 180620
- **next** [Deep Double Descent: Where Bigger Models and More Data Can Hurt](191204_Deep_Double_Descent.md) · 191204
- **next** [Grokking: Generalization Beyond Overfitting on Small Algorithmic Datasets](220106_Grokking_Generalization_Beyond_Overfitting.md) · 220106
- **next** [Deep Learning is Not So Mysterious or Different](250303_Paper_Deep_Learning_Is_Not_So_Mysterious_Or_Different.md) · 250303 — 250303 answers 161110's random-label mystery: PAC-Bayes with a correctly computed compression term is non-vacuous, soft inductive bias selects the generalizing solution

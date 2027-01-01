# Decoupled Weight Decay Regularization (AdamW)

**Source** ICLR 2019 · 2017-11-14 · [original](https://arxiv.org/abs/1711.05101) · Ilya Loshchilov, Frank Hutter (University of Freiburg)
**Difficulty** L3 · **Verdict** CORE

## Abstract
A paper that discovers and fixes the bug that L2 regularization and weight decay are mathematically equivalent in SGD but produce **different results** in Adam. It identifies the cause of Adam's generalization performance lagging behind SGD+momentum: Adam's adaptive learning rate distorts the effect of weight decay. It proposes AdamW, which **decouples** weight decay from the gradient-based update, enabling Adam to achieve generalization performance competitive with SGD. ~29K+ citations; the de facto standard optimizer for modern LLM training.

## Progression
- **prev** [Adam: A Method for Stochastic Optimization](141222_Adam_A_Method_For_Stochastic_Optimization.md) · 141222

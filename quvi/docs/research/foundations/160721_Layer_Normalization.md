# Layer Normalization

**Source** arXiv preprint · 2016-07-21 · [original](https://arxiv.org/abs/1607.06450) · Jimmy Lei Ba, Jamie Ryan Kiros, Geoffrey E. Hinton (University of Toronto)
**Difficulty** L3 · **Verdict** CORE

## Abstract
Proposes **Layer Normalization**, which solves the limitations of Batch Normalization — batch-size dependence and inapplicability to RNNs. It normalizes by computing the mean and variance over all neurons in a single layer within a single training sample, rather than over a mini-batch. Because it performs the same computation at training and test time, it is independent of batch size and directly applicable to RNNs and Transformers. It later became a core component of the Transformer (2017) and established itself as the standard normalization technique of modern LLMs.

## Progression
- **prev** [Batch Normalization: Accelerating Deep Network Training by Reducing Internal Covariate Shift](150211_Batch_Normalization_Accelerating_Deep_Network_Training.md) · 150211
- **next** [An Image is Worth 16x16 Words: Transformers for Image Recognition at Scale](201022_An_Image_Is_Worth_16x16_Words_Transformers_For_Image_Recognition.md) · 201022
- **next** [LLaMA: Open and Efficient Foundation Language Models](230227_LLaMA_Open_And_Efficient_Foundation_Language_Models.md) · 230227

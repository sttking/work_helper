# Efficient Estimation of Word Representations in Vector Space

**Source** ICLR 2013 Workshop · 2013-01-16 · [original](https://arxiv.org/abs/1301.3781) · Tomas Mikolov, Kai Chen, Greg Corrado, Jeffrey Dean (Google)
**Difficulty** L4 · **Verdict** CORE

## Abstract

**Building on the foundation laid by the [Neural Probabilistic Language Model(030101)](030101_A_Neural_Probabilistic_Language_Model.md), which first introduced the concept of distributed representation and established the basis of neural LMs, this paper simplifies and scales that representation into CBOW/Skip-gram — trainable on a 1.6-billion-word corpus in a single day — making vector arithmetic such as `king - man + woman ≈ queen` possible.**

This paper proposes two new model architectures — **CBOW (Continuous Bag-of-Words)** and **Skip-gram** — for computing continuous vector representations of words from very large datasets. Compared to prior neural-network-based models, it **dramatically reduces computational cost** while greatly improving the quality of word vectors. High-quality word vectors can be learned from a 1.6-billion-word dataset **in under a day**, and the learned vectors capture both syntactic and semantic similarity simultaneously, enabling **vector arithmetic** such as `king - man + woman ≈ queen`. This paper drove the paradigm shift from sparse/symbolic representations to **dense distributed representation**.

## Progression
- **prev** [A Neural Probabilistic Language Model](030101_A_Neural_Probabilistic_Language_Model.md) · 030101
- **next** [Attention Is All You Need](170612_Attention_Is_All_You_Need.md) · 170612
- **next** [GloVe: Global Vectors for Word Representation](141025_GloVe_Global_Vectors_For_Word_Representation.md) · 141025
- **next** [Deep contextualized word representations](180215_Deep_Contextualized_Word_Representations.md) · 180215
- **next** [BERT: Pre-training of Deep Bidirectional Transformers for Language Understanding](181011_BERT_Pre_Training_Of_Deep_Bidirectional_Transformers.md) · 181011
- **next** [Language Models are Unsupervised Multitask Learners](190214_Language_Models_Are_Unsupervised_Multitask_Learners.md) · 190214

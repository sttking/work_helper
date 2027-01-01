# A Neural Probabilistic Language Model

**Source** JMLR · 2003-01-01 · [original](https://www.jmlr.org/papers/v3/bengio03a.html) · Yoshua Bengio, Réjean Ducharme, Pascal Vincent, Christian Jauvin (Université de Montréal)
**Difficulty** L4 · **Verdict** CORE

## Abstract

Proposes a **neural language model** that learns the probability distribution of natural language with a neural network. The key innovation is to learn a **distributed representation (embedding)** for each word jointly with the language model. This addresses the **curse of dimensionality**, a fundamental limitation of n-gram models — because similar words have similar embeddings, the model can generalize to word combinations never seen in the training data. This paper is the origin of neural language modeling, leading to Word2Vec (2013), BERT (2018), and the GPT series.

## Progression
- **next** [Language Models are Few-Shot Learners](200528_Language_Models_Are_Few_Shot_Learners.md) · 200528
- **next** [Efficient Estimation of Word Representations in Vector Space](130116_Efficient_Estimation_Of_Word_Representations_In_Vector_Space.md) · 130116
- **next** [GloVe: Global Vectors for Word Representation](141025_GloVe_Global_Vectors_For_Word_Representation.md) · 141025
- **next** [Language Models are Unsupervised Multitask Learners](190214_Language_Models_Are_Unsupervised_Multitask_Learners.md) · 190214

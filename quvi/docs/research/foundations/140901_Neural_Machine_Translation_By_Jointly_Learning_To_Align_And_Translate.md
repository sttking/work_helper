# Neural Machine Translation by Jointly Learning to Align and Translate

**Source** ICLR 2015 · 2014-09-01 · [original](https://arxiv.org/abs/1409.0473) · Dzmitry Bahdanau (Jacobs University Bremen), Kyunghyun Cho (Université de Montréal), Yoshua Bengio (Université de Montréal, CIFAR)
**Difficulty** L4 · **Verdict** CORE

## Abstract

Existing neural machine translation models used an encoder-decoder structure in which the encoder compresses the entire source sentence into a single **fixed-length vector** and the decoder then generates the translation from that vector. Under the hypothesis that this fixed-length vector is a performance bottleneck, this paper proposes an attention mechanism that lets the model automatically **(soft-)search the relevant parts** of the source sentence when predicting each target word. With this, it achieves performance on par with the existing phrase-based SOTA in English-French translation, and qualitatively confirms that the learned alignment agrees with linguistic intuition. The attention mechanism proposed in this paper later became a core component of the Transformer (2017) and thus came to form the foundation of modern AI.

## Progression
- **prev** [Long Short-Term Memory](971115_Long_Short_Term_Memory.md) · 971115
- **next** [Attention Is All You Need](170612_Attention_Is_All_You_Need.md) · 170612
- **next** [Sequence to Sequence Learning with Neural Networks](140910_Sequence_To_Sequence_Learning_Neural_Networks.md) · 140910
- **next** [BERT: Pre-training of Deep Bidirectional Transformers for Language Understanding](181011_BERT_Pre_Training_Of_Deep_Bidirectional_Transformers.md) · 181011

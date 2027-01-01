# Sequence to Sequence Learning with Neural Networks

**Source** NeurIPS 2014 · 2014-09-10 · [original](https://arxiv.org/abs/1409.3215) · Ilya Sutskever, Oriol Vinyals, Quoc V. Le (Google)
**Difficulty** L4 · **Verdict** CORE

## Abstract

Deep Neural Networks (DNN) achieve excellent performance on fixed-dimensional inputs and outputs, but cannot be applied directly to the problem of mapping a variable-length sequence to another variable-length sequence. This paper presents a general approach that performs end-to-end sequence learning with minimal assumptions about sequence structure. It uses a two-LSTM architecture in which a multilayer LSTM encoder compresses the input sequence into a fixed-dimensional vector, and another multilayer LSTM decoder generates the output sequence from that vector. On the WMT'14 English-to-French translation task it achieves a BLEU of 34.8, surpassing phrase-based SMT (33.3), and improves to 36.5 when used to rerank the 1000-best candidates of SMT. The finding that reversing the word order of the input sequence greatly improves performance is also a key contribution.

## Progression
- **prev** [Neural Machine Translation by Jointly Learning to Align and Translate](140901_Neural_Machine_Translation_By_Jointly_Learning_To_Align_And_Translate.md) · 140901
- **prev** [Long Short-Term Memory](971115_Long_Short_Term_Memory.md) · 971115
- **next** [Distilling the Knowledge in a Neural Network](150309_Distilling_The_Knowledge_In_A_Neural_Network.md) · 150309
- **next** [Ilya Sutskever: Sequence to Sequence Learning with Neural Networks — What a Decade](241213_ilya_sutskever_neurips_2024_sequence_to_sequence_what_a_decade.md) · 241213

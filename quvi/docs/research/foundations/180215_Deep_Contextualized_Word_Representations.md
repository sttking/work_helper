# Deep contextualized word representations

**Source** NAACL 2018 (Best Paper) · 2018-02-15 · [original](https://arxiv.org/abs/1802.05365) · Matthew E. Peters, Mark Neumann, Mohit Iyyer, Matt Gardner, Christopher Clark, Kenton Lee, Luke Zettlemoyer (Allen Institute for Artificial Intelligence, University of Washington)
**Difficulty** L3 · **Verdict** CORE

## Abstract

Proposes **ELMo (Embeddings from Language Models)**, which learns word representations whose meaning **varies with context**.
**Going beyond the limitation of [GloVe (141025)](141025_GloVe_Global_Vectors_For_Word_Representation.md), which learned a single static vector per word from global co-occurrence statistics, this paper combines the internal states of a biLSTM language model to produce contextual embeddings that vary by context, achieving SOTA on 6 NLP tasks.**
It combines the internal states of a bidirectional LSTM language model pre-trained on a large corpus to produce a contextualized embedding for each token. Key finding: different LSTM layers capture different levels of linguistic information — lower layers capture syntax, upper layers capture semantics. Adding ELMo to existing models **achieved SOTA on 6 NLP tasks**, including QA, textual entailment, sentiment analysis, NER, coreference resolution, and semantic role labeling. This paper is the starting point of the **pre-trained contextualized representation → fine-tuning** paradigm and a turning point leading directly to BERT (2018) and GPT (2018).

## Progression
- **prev** [Attention Is All You Need](170612_Attention_Is_All_You_Need.md) · 170612
- **prev** [Efficient Estimation of Word Representations in Vector Space](130116_Efficient_Estimation_Of_Word_Representations_In_Vector_Space.md) · 130116
- **prev** [GloVe: Global Vectors for Word Representation](141025_GloVe_Global_Vectors_For_Word_Representation.md) · 141025
- **next** [Improving Language Understanding by Generative Pre-Training](180611_Improving_Language_Understanding_Generative_Pre_Training.md) · 180611
- **next** [BERT: Pre-training of Deep Bidirectional Transformers for Language Understanding](181011_BERT_Pre_Training_Of_Deep_Bidirectional_Transformers.md) · 181011

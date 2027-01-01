# Retrieval-Augmented Generation for Knowledge-Intensive NLP Tasks

**Source** NeurIPS 2020 · 2020-05-22 · [original](https://arxiv.org/abs/2005.11401) · Patrick Lewis, Ethan Perez, Aleksandra Piktus, Fabio Petroni, Vladimir Karpukhin, Naman Goyal, Heinrich Küttler, Mike Lewis, Wen-tau Yih, Tim Rocktäschel, Sebastian Riedel, Douwe Kiela (Facebook AI Research; University College London; New York University)
**Difficulty** L3 · **Verdict** CORE

## Abstract

Proposes the **Retrieval-Augmented Generation (RAG)** model, which combines a pretrained language model's parametric memory with non-parametric memory (an external Wikipedia dense vector index). It addresses the fundamental problem that the knowledge a language model encodes during training is limited in factual accuracy and recency, and that modifying that knowledge requires retraining the entire model. RAG retrieves Wikipedia documents with DPR (Dense Passage Retriever), then a BART seq2seq model generates the output conditioned on them, in two variants — **RAG-Sequence**, which uses the same document for the entire sequence, and **RAG-Token**, which can reference a different document per token. It achieves state-of-the-art on open-domain QA, surpassing both extractive and closed-book models, and on knowledge-intensive generation tasks it produces more specific, diverse, and factual language than parametric-only baselines. Because world knowledge lives in the index rather than the weights, it can be updated by **replacing the non-parametric memory** with no retraining.

## Progression
- **prev** [Attention Is All You Need](170612_Attention_Is_All_You_Need.md) · 170612
- **prev** [REALM: Retrieval-Augmented Language Model Pre-Training](../context_memory/200210_REALM_Retrieval_Augmented_Language_Model_Pre_Training.md) · 200210
- **prev** [BERT: Pre-training of Deep Bidirectional Transformers for Language Understanding](181011_BERT_Pre_Training_Of_Deep_Bidirectional_Transformers.md) · 181011
- **prev** [Exploring the Limits of Transfer Learning with a Unified Text-to-Text Transformer](191023_Exploring_Limits_Of_Transfer_Learning_T5.md) · 191023
- **prev** [Scaling Laws for Neural Language Models](200123_Scaling_Laws_For_Neural_Language_Models.md) · 200123
- **next** [Language Models are Few-Shot Learners](200528_Language_Models_Are_Few_Shot_Learners.md) · 200528
- **next** [Self-RAG: Learning to Retrieve, Generate, and Critique through Self-Reflection](../context_memory/231017_Self_RAG_Learning_To_Retrieve_Generate_Critique.md) · 231017
- **next** [RAPTOR: Recursive Abstractive Processing for Tree-Organized Retrieval](../context_memory/240131_RAPTOR_Recursive_Abstractive_Processing_Tree_Organized_Retrieval.md) · 240131
- **next** [GraphRAG: From Local to Global with Graph-Based RAG](../context_memory/240424_GraphRAG_From_Local_To_Global.md) · 240424
- **next** [MemGPT: Towards LLMs as Operating Systems](../context_memory/231012_MemGPT_Towards_LLMs_As_Operating_Systems.md) · 231012 — re-pointed from the removed context_memory duplicate of this paper
- **see also** [Precise Zero-Shot Dense Retrieval without Relevance Labels (HyDE)](../context_memory/221220_HyDE_Precise_Zero_Shot_Dense_Retrieval.md) · 221220

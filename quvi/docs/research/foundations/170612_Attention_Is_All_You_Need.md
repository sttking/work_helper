# Attention Is All You Need

**Source** NeurIPS 2017 · 2017-06-12 · [original](https://arxiv.org/abs/1706.03762) · Ashish Vaswani, Noam Shazeer, Niki Parmar, Jakob Uszkoreit, Llion Jones, Aidan N. Gomez, Lukasz Kaiser, Illia Polosukhin (Google Brain, Google Research, University of Toronto)
**Difficulty** L4 · **Verdict** STAR

## Abstract

**Building on the foundation of [Bahdanau Attention(140901)](140901_Neural_Machine_Translation_By_Jointly_Learning_To_Align_And_Translate.md), which introduced alignment-based attention into RNN seq2seq to jointly learn alignment and translation, this paper completely removes recurrence and convolution and proposes the Transformer, composed solely of self-attention, elevating the attention mechanism from an auxiliary tool to the core architecture.**

Prior sequence transduction models were based on encoder-decoder RNNs or CNNs, and even the best-performing models used an encoder-decoder connected by an attention mechanism. This paper **completely removes** recurrence and convolution and proposes a new architecture, the **Transformer**, composed **solely of attention mechanisms**. On machine translation benchmarks it achieved 28.4 BLEU on WMT 2014 English-German and 41.8 BLEU on English-French, setting a new SOTA, and was trained in **3.5 days on 8 GPUs**, drastically reducing training cost relative to the prior best model.

## Progression
- **prev** [Efficient Estimation of Word Representations in Vector Space](130116_Efficient_Estimation_Of_Word_Representations_In_Vector_Space.md) · 130116
- **prev** [Neural Machine Translation by Jointly Learning to Align and Translate](140901_Neural_Machine_Translation_By_Jointly_Learning_To_Align_And_Translate.md) · 140901
- **prev** [Deep learning](150528_Deep_Learning.md) · 150528
- **prev** [Deep Residual Learning for Image Recognition](151210_Deep_Residual_Learning_For_Image_Recognition.md) · 151210
- **prev** [Long Short-Term Memory](971115_Long_Short_Term_Memory.md) · 971115
- **prev** [Outrageously Large Neural Networks: The Sparsely-Gated Mixture-of-Experts Layer](170123_Outrageously_Large_Neural_Networks_Sparsely_Gated_MoE.md) · 170123
- **next** [Deep contextualized word representations](180215_Deep_Contextualized_Word_Representations.md) · 180215
- **next** [Improving Language Understanding by Generative Pre-Training](180611_Improving_Language_Understanding_Generative_Pre_Training.md) · 180611
- **next** [BERT: Pre-training of Deep Bidirectional Transformers for Language Understanding](181011_BERT_Pre_Training_Of_Deep_Bidirectional_Transformers.md) · 181011
- **next** [Language Models are Unsupervised Multitask Learners](190214_Language_Models_Are_Unsupervised_Multitask_Learners.md) · 190214
- **next** [Exploring the Limits of Transfer Learning with a Unified Text-to-Text Transformer](191023_Exploring_Limits_Of_Transfer_Learning_T5.md) · 191023
- **next** [Scaling Laws for Neural Language Models](200123_Scaling_Laws_For_Neural_Language_Models.md) · 200123
- **next** [Retrieval-Augmented Generation for Knowledge-Intensive NLP Tasks](200522_Retrieval_Augmented_Generation_For_Knowledge_Intensive_NLP_Tasks.md) · 200522
- **next** [Language Models are Few-Shot Learners](200528_Language_Models_Are_Few_Shot_Learners.md) · 200528
- **next** [An Image is Worth 16x16 Words: Transformers for Image Recognition at Scale](201022_An_Image_Is_Worth_16x16_Words_Transformers_For_Image_Recognition.md) · 201022
- **next** [Learning Transferable Visual Models From Natural Language Supervision](210226_Learning_Transferable_Visual_Models_From_Natural_Language_Supervision.md) · 210226
- **next** [RoFormer: Enhanced Transformer with Rotary Position Embedding](210420_RoFormer_Enhanced_Transformer_Rotary_Position_Embedding.md) · 210420
- **next** [Chain-of-Thought Prompting Elicits Reasoning in Large Language Models](220128_Chain_Of_Thought_Prompting_Elicits_Reasoning.md) · 220128
- **next** [Andrej Karpathy: Tesla AI, Self-Driving, Optimus, Aliens, and AGI](221029_andrej_karpathy_tesla_ai_self_driving_optimus_agi_lex_fridman.md) · 221029
- **next** [LLaMA: Open and Efficient Foundation Language Models](230227_LLaMA_Open_And_Efficient_Foundation_Language_Models.md) · 230227
- **next** [Ilya Sutskever — Why next-token prediction could surpass human intelligence](230327_ilya_sutskever_next_token_prediction_surpass_human_intelligence.md) · 230327
- **next** [Mamba: Linear-Time Sequence Modeling with Selective State Spaces](231201_Mamba_Linear_Time_Sequence_Modeling_Selective_State_Spaces.md) · 231201
- **next** [Sholto Douglas & Trenton Bricken — How LLMs actually think](240328_sholto_douglas_trenton_bricken_how_llms_actually_think.md) · 240328
- **next** [Geoffrey Hinton Nobel Prize Lecture: Boltzmann Machines](241208_geoffrey_hinton_nobel_lecture_boltzmann_machines.md) · 241208
- **next** [Geoffrey Hinton and Jeff Dean in Conversation — Recorded Live at NeurIPS 2025](251204_geoffrey_hinton_jeff_dean_neurips_conversation.md) · 251204
- **next** [Łukasz Kaiser — The Brain Behind OpenAI & Google: Transformers, Reasoning Models, and the Path Forward](251218_lukasz_kaiser_transformer_reasoning_models_openai.md) · 251218

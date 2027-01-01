# Improving Language Understanding by Generative Pre-Training

**Source** OpenAI Technical Report · 2018-06-11 · [original](https://openai.com/index/language-unsupervised/) · Alec Radford, Karthik Narasimhan, Tim Salimans, Ilya Sutskever (OpenAI)
**Difficulty** L4 · **Verdict** CORE

## Abstract

Proposes a semi-supervised approach that **generatively pre-trains** a language model on a large unlabeled text corpus and then performs **discriminative fine-tuning** on each downstream task. Unlike prior approaches, it shows that a pre-trained model can adapt to diverse NLP tasks through input transformation alone, without designing a task-specific architecture. ✅ It "significantly improv[es] upon the state of the art in **9 out of the 12 tasks** studied," with absolute improvements of **+8.9% on commonsense reasoning (Stories Cloze Test)**, **+5.7% on question answering (RACE)**, **+1.5% on textual entailment (MultiNLI)** — and **+5.5% on the then-new GLUE multi-task benchmark**, the fourth headline figure this doc previously omitted. The paper also "analyzed zero-shot behaviors of the pre-trained model on **four different settings**." This became the starting point of the [foundation model concept (210816)](210816_On_Opportunities_Risks_Foundation_Models.md) — that a single pre-trained model can transfer to diverse downstream tasks.

## Progression
- **prev** [Attention Is All You Need](170612_Attention_Is_All_You_Need.md) · 170612
- **prev** [Deep contextualized word representations](180215_Deep_Contextualized_Word_Representations.md) · 180215
- **next** [Language Models are Few-Shot Learners](200528_Language_Models_Are_Few_Shot_Learners.md) · 200528
- **next** [BERT: Pre-training of Deep Bidirectional Transformers for Language Understanding](181011_BERT_Pre_Training_Of_Deep_Bidirectional_Transformers.md) · 181011
- **next** [Language Models are Unsupervised Multitask Learners](190214_Language_Models_Are_Unsupervised_Multitask_Learners.md) · 190214
- **next** [Scaling Laws for Neural Language Models](200123_Scaling_Laws_For_Neural_Language_Models.md) · 200123
- **next** [On the Opportunities and Risks of Foundation Models](210816_On_Opportunities_Risks_Foundation_Models.md) · 210816
- **next** [LLaMA: Open and Efficient Foundation Language Models](230227_LLaMA_Open_And_Efficient_Foundation_Language_Models.md) · 230227
- **next** [State of GPT](230523_andrej_karpathy_state_of_gpt.md) · 230523

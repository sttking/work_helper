# Training Compute-Optimal Large Language Models

**Source** NeurIPS 2022 · 2022-03-29 · [original](https://arxiv.org/abs/2203.15556) · Jordan Hoffmann, Sebastian Borgeaud, Arthur Mensch, Elena Buchatskaya, ..., Oriol Vinyals, Laurent Sifre (DeepMind)
**Difficulty** L4 · **Verdict** CORE

## Abstract

"Scaling Laws" (Kaplan 2020) recommended concentrating compute investment on model size, but this paper shows that conclusion was **incomplete**. Training **more than 400 models** ranging from 70M to 16B parameters on 5B to 500B tokens, it finds that to be compute-optimal, when model size is doubled the number of training tokens must also be doubled **by the same ratio**. Based on this finding, it trains the 70B-parameter **Chinchilla**, which achieves SOTA on MMLU at **67.6%** while using a 4x larger Gopher (280B).

## Progression
- **prev** [Language Models are Few-Shot Learners](200528_Language_Models_Are_Few_Shot_Learners.md) · 200528
- **prev** [The Bitter Lesson](190313_blog_the_bitter_lesson_rich_sutton.md) · 190313
- **prev** [Scaling Laws for Neural Language Models](200123_Scaling_Laws_For_Neural_Language_Models.md) · 200123
- **prev** [The Scaling Hypothesis](200528_blog_the_scaling_hypothesis_gwern.md) · 200528
- **next** [LLaMA: Open and Efficient Foundation Language Models](230227_LLaMA_Open_And_Efficient_Foundation_Language_Models.md) · 230227
- **next** [Llama 2: Open Foundation and Fine-Tuned Chat Models](230718_Llama_2_Open_Foundation_And_Fine_Tuned_Chat_Models.md) · 230718
- **next** [Why the biggest AI models can't solve simple puzzles (LLMs Won't Lead to AGI)](240611_francois_chollet_why_llms_wont_lead_to_agi.md) · 240611
- **next** [Ilya Sutskever: Sequence to Sequence Learning with Neural Networks — What a Decade](241213_ilya_sutskever_neurips_2024_sequence_to_sequence_what_a_decade.md) · 241213
- **next** [Ilya Sutskever – We're moving from the age of scaling to the age of research](251125_ilya_sutskever_age_of_scaling_to_age_of_research.md) · 251125
- **next** [Punctuated Equilibria in Artificial Intelligence: The Institutional Scaling Law and the Speciation of Sovereign AI](260315_Punctuated_Equilibria_In_Artificial_Intelligence.md) · 260315
- **next** [ATLAS: Adaptive Transfer Scaling Laws for Multilingual Pretraining, Finetuning, and Decoding the Curse of Multilinguality](../model_training/251024_Paper_ATLAS_Adaptive_Transfer_Scaling_Laws_For_Multilingual_Pretraining_Finetuning_And_Decoding_The_Curse_Of_Multilinguality.md) · 251024 — decomposes Chinchilla's scalar D into monolingual source + matrix-selected transfer languages + remainder, weighted by measured cross-lingual transfer

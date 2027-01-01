# Scaling Laws for Neural Language Models

**Source** arXiv preprint · 2020-01-23 · [original](https://arxiv.org/abs/2001.08361) · Jared Kaplan, Sam McCandlish, Tom Henighan, Tom B. Brown, Benjamin Chess, Rewon Child, Scott Gray, Alec Radford, Jeffrey Wu, Dario Amodei (OpenAI)
**Difficulty** L4 · **Verdict** CORE

## Abstract

This paper studies **empirical scaling laws** for the cross-entropy loss of neural language models. Loss follows a **power-law** relationship with model size (N), dataset size (D), and the compute used for training (C), with some trends holding over **more than 7 orders of magnitude**. Architecture details such as network width or depth have **minimal effect** over a wide range. The paper presents simple equations that determine the optimal allocation of a fixed compute budget, and the key finding is: **larger models are far more sample-efficient**, so compute-optimal training means training very large models on **relatively little data, stopping well before convergence**.

## Progression
- **prev** [Attention Is All You Need](170612_Attention_Is_All_You_Need.md) · 170612
- **prev** [Improving Language Understanding by Generative Pre-Training](180611_Improving_Language_Understanding_Generative_Pre_Training.md) · 180611
- **prev** [Language Models are Unsupervised Multitask Learners](190214_Language_Models_Are_Unsupervised_Multitask_Learners.md) · 190214
- **prev** [The Bitter Lesson](190313_blog_the_bitter_lesson_rich_sutton.md) · 190313
- **next** [Language Models are Few-Shot Learners](200528_Language_Models_Are_Few_Shot_Learners.md) · 200528
- **next** [Retrieval-Augmented Generation for Knowledge-Intensive NLP Tasks](200522_Retrieval_Augmented_Generation_For_Knowledge_Intensive_NLP_Tasks.md) · 200522
- **next** [The Scaling Hypothesis](200528_blog_the_scaling_hypothesis_gwern.md) · 200528
- **next** [An Image is Worth 16x16 Words: Transformers for Image Recognition at Scale](201022_An_Image_Is_Worth_16x16_Words_Transformers_For_Image_Recognition.md) · 201022
- **next** [Reward is Enough](210601_Reward_Is_Enough.md) · 210601
- **next** [Training Compute-Optimal Large Language Models](220329_Training_Compute_Optimal_Large_Language_Models.md) · 220329
- **next** [Emergent Abilities of Large Language Models](220615_Emergent_Abilities_Of_Large_Language_Models.md) · 220615
- **next** [LLaMA: Open and Efficient Foundation Language Models](230227_LLaMA_Open_And_Efficient_Foundation_Language_Models.md) · 230227
- **next** [GPT-4 Technical Report](230315_GPT4_Technical_Report.md) · 230315
- **next** [Ilya Sutskever — Why next-token prediction could surpass human intelligence](230327_ilya_sutskever_next_token_prediction_surpass_human_intelligence.md) · 230327
- **next** [Why the biggest AI models can't solve simple puzzles (LLMs Won't Lead to AGI)](240611_francois_chollet_why_llms_wont_lead_to_agi.md) · 240611
- **next** [Scaling LLM Test-Time Compute Optimally can be More Effective than Scaling Model Parameters](240806_Scaling_LLM_Test_Time_Compute.md) · 240806
- **next** [Geoffrey Hinton Nobel Prize Lecture: Boltzmann Machines](241208_geoffrey_hinton_nobel_lecture_boltzmann_machines.md) · 241208
- **next** [Ilya Sutskever: Sequence to Sequence Learning with Neural Networks — What a Decade](241213_ilya_sutskever_neurips_2024_sequence_to_sequence_what_a_decade.md) · 241213
- **next** [Scaling Test Time Compute to Multi-Agent Civilizations — Noam Brown](250619_noam_brown_scaling_test_time_compute_multi_agent.md) · 250619
- **next** [Ilya Sutskever – We're moving from the age of scaling to the age of research](251125_ilya_sutskever_age_of_scaling_to_age_of_research.md) · 251125
- **next** [Punctuated Equilibria in Artificial Intelligence: The Institutional Scaling Law and the Speciation of Sovereign AI](260315_Punctuated_Equilibria_In_Artificial_Intelligence.md) · 260315
- **next** [Chai Discovery's Bitter Lesson: Drug Design Is Another Scaling Problem](260804_Blog_Chai_Discoverys_Bitter_Lesson_Drug_Design_Is_Another_Scaling_Problem.md) · 260804 — made the scaling relationship measurable for text; Chai applies the same discipline in a non-language modality
- **next** [ATLAS: Adaptive Transfer Scaling Laws for Multilingual Pretraining, Finetuning, and Decoding the Curse of Multilinguality](../model_training/251024_Paper_ATLAS_Adaptive_Transfer_Scaling_Laws_For_Multilingual_Pretraining_Finetuning_And_Decoding_The_Curse_Of_Multilinguality.md) · 251024 — the English-only scaling-law lineage this paper is written against — 400+ training languages, 48 evaluation languages

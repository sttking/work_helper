# John Schulman (OpenAI Cofounder) — Reasoning, RLHF, & Plan for 2027 AGI

**Source** Dwarkesh Podcast (OpenAI Cofounder) · 2024-05-15 · [original](https://www.youtube.com/watch?v=Wo95ob_s_NI) · John Schulman (Dwarkesh Podcast)
**Difficulty** L3 · **Verdict** CORE

## Summary
- Pre-training buys knowledge; post-training buys personality, skill and safety — and most of GPT-4's ~100-Elo gain after launch came from post-training alone, not a bigger model.
- The next unlock is long-horizon RL: models coherent for ~5 minutes trained up to hour-, week- and month-scale projects, with sparse-reward credit assignment as the binding bottleneck.
- Alignment is a governance artifact, not a fix: a Model Spec ranking developer > operator > user, plus deployment paced by social coordination rather than by capability.

## Progression
Schulman complements, from the perspective of an internal implementer, the RLHF pipeline that [State of GPT](230523_andrej_karpathy_state_of_gpt.md) (2023, Karpathy) explained from the perspective of an outside educator. Where Karpathy said "RLHF is a research area; implementing it yourself is not recommended," Schulman lays out concretely how he actually made it work. He also backs up — with empirical evidence that GPT-4's 100-point Elo improvement came mostly from post-training — what Sutskever conceptually declared in [Ilya Sutskever — Why next-token prediction could surpass human intelligence](230327_ilya_sutskever_next_token_prediction_surpass_human_intelligence.md) (2023), namely that "RLHF is 99% of AI."

- **prev** [Training language models to follow instructions with human feedback](220304_Training_Language_Models_To_Follow_Instructions_With_Human_Feedback.md) · 220304
- **prev** [Proximal Policy Optimization Algorithms](170720_Proximal_Policy_Optimization_Algorithms.md) · 170720
- **prev** [Ilya Sutskever — Why next-token prediction could surpass human intelligence](230327_ilya_sutskever_next_token_prediction_surpass_human_intelligence.md) · 230327
- **prev** [State of GPT](230523_andrej_karpathy_state_of_gpt.md) · 230523
- **prev** [Sholto Douglas & Trenton Bricken — How LLMs actually think](240328_sholto_douglas_trenton_bricken_how_llms_actually_think.md) · 240328
- **next** [Learning to Reason with LLMs](240912_blog_learning_to_reason_with_llms_openai.md) · 240912
- **next** [Ilya Sutskever: Sequence to Sequence Learning with Neural Networks — What a Decade](241213_ilya_sutskever_neurips_2024_sequence_to_sequence_what_a_decade.md) · 241213
- **next** [Andrej Karpathy — "We're summoning ghosts, not building animals"](251017_andrej_karpathy_summoning_ghosts_not_building_animals.md) · 251017
- **next** [Inference-Time Steering for Cross-Lingual Factual Consistency in LLMs](260721_Paper_Inference_Time_Steering_For_Cross_Lingual_Factual_Consistency_In_LLMs.md) · 260721 — English-only RLHF transfers cross-lingually (behavior); this tests the complement and finds knowledge does not transfer symmetrically
- **peer** [What's Next After RLHF? — Diogo Almeida, TypeSafe AI](260731_Blog_Whats_Next_After_RLHF_Diogo_Almeida.md) · 260731
- **see also** [Scaling Monosemanticity: Extracting Interpretable Features from Claude 3 Sonnet](240521_blog_scaling_monosemanticity_anthropic.md) · 240521

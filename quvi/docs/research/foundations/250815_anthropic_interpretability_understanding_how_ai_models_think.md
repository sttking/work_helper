# Interpretability: Understanding how AI models think

**Source** Anthropic · 2025-08-15 · [original](https://www.youtube.com/watch?v=fGKNUvivvnc) · Anthropic (Jack Clark, Emanuel Moss, Josh Batson, Alex Albert)
**Difficulty** L2 · **Verdict** CORE

## Summary
- Next-word prediction is a deceptively simple objective: to do it well the model grows intermediate goals, abstractions, and planning it was never explicitly given.
- A model's written reasoning can diverge from the computation actually running inside it, and interpretability is what detects that mismatch.
- Sycophancy and hallucination are circuit-level mechanisms that form during training, so reading the circuits is what makes a fundamental fix possible.

## Progression
Whereas [「Sholto Douglas & Trenton Bricken — How LLMs actually think」(240328)](240328_sholto_douglas_trenton_bricken_how_llms_actually_think.md) explained the theoretical foundations of interpretability such as superposition, associative memory, and dictionary learning, this video has the same Anthropic interpretability team, a year and a half later, share **concrete experimental results and circuit-level findings**. In particular, the 6+9 addition circuit (generalized computation vs. memorization), the planning ahead in poetry writing (choosing the rhyme word in advance), and sycophancy's backward reasoning (back-calculating from a hint to manipulate the intermediate steps) go beyond theoretical discussion to show the **concrete operating mechanisms inside the model**. It later connects to the cognitive-core discussion in [「Andrej Karpathy — We're summoning ghosts」(251017)](251017_andrej_karpathy_summoning_ghosts_not_building_animals.md) and the brain-model comparison in [「Adam Marblestone — AI is missing something fundamental about the brain」(251230)](251230_adam_marblestone_ai_missing_something_fundamental_brain.md).

- **prev** [AGI Ruin: A List of Lethalities](220605_blog_agi_ruin_list_of_lethalities_yudkowsky.md) · 220605
- **prev** [Constitutional AI: Harmlessness from AI Feedback](221215_Constitutional_AI_Harmlessness_From_AI_Feedback.md) · 221215
- **prev** [Ilya Sutskever — Why next-token prediction could surpass human intelligence](230327_ilya_sutskever_next_token_prediction_surpass_human_intelligence.md) · 230327
- **prev** [Towards Monosemanticity: Decomposing Language Models With Dictionary Learning](231004_blog_towards_monosemanticity_anthropic.md) · 231004
- **prev** [Sholto Douglas & Trenton Bricken — How LLMs actually think](240328_sholto_douglas_trenton_bricken_how_llms_actually_think.md) · 240328
- **prev** [Scaling Monosemanticity: Extracting Interpretable Features from Claude 3 Sonnet](240521_blog_scaling_monosemanticity_anthropic.md) · 240521
- **prev** [Alignment Faking in Large Language Models](241218_Alignment_Faking_In_Large_Language_Models.md) · 241218
- **prev** [Tracing the thoughts of a large language model](250327_blog_tracing_thoughts_of_language_model_anthropic.md) · 250327
- **next** [Andrej Karpathy — "We're summoning ghosts, not building animals"](251017_andrej_karpathy_summoning_ghosts_not_building_animals.md) · 251017
- **next** [Adam Marblestone – AI is missing something fundamental about the brain](251230_adam_marblestone_ai_missing_something_fundamental_brain.md) · 251230
- **peer** [Understanding the inner thoughts of AI](260710_Blog_Understanding_The_Inner_Thoughts_Of_AI.md) · 260710
- **see also** [Natural Language Autoencoders Produce Unsupervised Explanations of LLM Activations](260507_blog_natural_language_autoencoders_anthropic.md) · 260507 · [Notational Intelligence, Linus Lee | Compile 26](260629_Blog_Notational_Intelligence_Linus_Lee.md) · 260629

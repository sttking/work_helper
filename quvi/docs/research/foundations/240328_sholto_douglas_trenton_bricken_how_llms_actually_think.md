# Sholto Douglas & Trenton Bricken — How LLMs actually think

**Source** Dwarkesh Podcast · 2024-03-28 · [original](https://www.youtube.com/watch?v=UTuuTTnjxMQ) · Dwarkesh Patel (Dwarkesh Podcast)
**Difficulty** L3 · **Verdict** CORE

## Summary
- Most intelligence is hierarchical associative memory: the cerebellum's associative circuit, Kanerva's 1980s algorithm, and Transformer attention converge on the same operation.
- Models are extremely underparameterized, not overparameterized — superposition packs in more features than neurons, and dictionary learning inverts it back into monosemantic features.
- The agent bottleneck is the nines of reliability, not context length: past ~99% per-step success, long-horizon chaining works, so agents arrive as a step function rather than smoothly.

## Progression
**AF(blog)-1 crossing + interpretability cross-link.** The reliability-nines concept ("99 → 99.9 → 99.99") starts from the reliability-bottleneck identification in [Ilya Sutskever — next-token prediction (230327)](230327_ilya_sutskever_next_token_prediction_surpass_human_intelligence.md) and develops into the 'march of the nines' (AF(blog)-1) in [Andrej Karpathy — We're summoning ghosts (251017)](251017_andrej_karpathy_summoning_ghosts_not_building_animals.md). The mechanistic interpretability discussion (superposition, dictionary learning) is extended in [Interpretability: Understanding how AI models think](250815_anthropic_interpretability_understanding_how_ai_models_think.md) (Anthropic, 250815) into analysis of the sycophancy mechanism and hallucination circuits. The view of the KV cache as a hidden channel of thought crosses with the KV-cache optimization discussion in the inference category. A year later, in [AMA: career advice given AGI, how I research ft. Sholto & Trenton (250325)](250325_blog_ama_career_advice_given_agi_dwarkesh.md), the same two speakers hold a follow-up conversation in which this episode's "intelligence = association" claim is extended into a diagnosis of LLMs' failure to generate cross-domain novel connections — newly addressing the structural limits of the pre-training objective and the primitiveness of memory scaffolding.

- **prev** [Attention Is All You Need](170612_Attention_Is_All_You_Need.md) · 170612
- **prev** [A Mathematical Framework for Transformer Circuits](211222_A_Mathematical_Framework_For_Transformer_Circuits.md) · 211222
- **prev** [Ilya Sutskever — Why next-token prediction could surpass human intelligence](230327_ilya_sutskever_next_token_prediction_surpass_human_intelligence.md) · 230327
- **prev** [Towards Monosemanticity: Decomposing Language Models With Dictionary Learning](231004_blog_towards_monosemanticity_anthropic.md) · 231004
- **next** [John Schulman: Reasoning, RLHF, & Plan for 2027 AGI](240515_john_schulman_reasoning_rlhf_plan_for_agi.md) · 240515
- **next** [Scaling Monosemanticity: Extracting Interpretable Features from Claude 3 Sonnet](240521_blog_scaling_monosemanticity_anthropic.md) · 240521
- **next** [Why the biggest AI models can't solve simple puzzles (LLMs Won't Lead to AGI)](240611_francois_chollet_why_llms_wont_lead_to_agi.md) · 240611
- **next** [Decoding Google Gemini — Jeff Dean](240911_jeff_dean_decoding_gemini_google_deepmind.md) · 240911
- **next** [Geoffrey Hinton Nobel Prize Lecture: Boltzmann Machines](241208_geoffrey_hinton_nobel_lecture_boltzmann_machines.md) · 241208
- **next** [AMA: career advice given AGI, how I research ft. Sholto & Trenton](250325_blog_ama_career_advice_given_agi_dwarkesh.md) · 250325
- **next** [Tracing the thoughts of a large language model](250327_blog_tracing_thoughts_of_language_model_anthropic.md) · 250327
- **next** [Interpretability: Understanding how AI models think](250815_anthropic_interpretability_understanding_how_ai_models_think.md) · 250815
- **next** [Andrej Karpathy — "We're summoning ghosts, not building animals"](251017_andrej_karpathy_summoning_ghosts_not_building_animals.md) · 251017
- **next** [Adam Marblestone – AI is missing something fundamental about the brain](251230_adam_marblestone_ai_missing_something_fundamental_brain.md) · 251230
- **next** [Michael Nielsen – How science actually progresses](260407_Blog_Michael_Nielsen_How_Science_Actually_Progresses.md) · 260407
- **next** [Eric Jang – Building AlphaGo from scratch](260515_Blog_Eric_Jang_Building_AlphaGo_From_Scratch.md) · 260515

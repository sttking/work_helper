# Why the biggest AI models can't solve simple puzzles (LLMs Won't Lead to AGI)

**Source** Dwarkesh Podcast (François Chollet & Mike Knoop) · 2024-06-11 · [original](https://www.youtube.com/watch?v=UakqL6Pj9xo) · François Chollet & Mike Knoop (Dwarkesh Podcast)
**Difficulty** L3 · **Verdict** CORE

## Summary
- Skill ≠ intelligence: an LLM is an interpolative memory of its training data, so climbing benchmark scores buys memory capacity rather than any actual intelligence.
- Intelligence is on-the-fly program synthesis for problems never seen before, and ARC is built to measure exactly that — which is why LLMs have stalled on it for four years.
- Chollet and Mike Knoop launch the $1M ARC-AGI Prize to pull research back toward hybrid deep-learning-plus-discrete-search, treating LLMs as an off-ramp on the path to AGI.

## Progression
This is the most systematic rebuttal to the "scaling law → capability improvement" paradigm established in [Scaling Laws for Neural Language Models](200123_Scaling_Laws_For_Neural_Language_Models.md) (2020) and [Training Compute-Optimal Large Language Models](220329_Training_Compute_Optimal_Large_Language_Models.md) (2022). Chollet introduces the distinction that scaling only raises skill, not intelligence, which directly rebuts the claim Sutskever makes in [Ilya Sutskever — Why next-token prediction could surpass human intelligence](230327_ilya_sutskever_next_token_prediction_surpass_human_intelligence.md) (2023) that "next-token prediction can surpass superhuman intelligence." It also aligns with the "four deficiencies of LLMs" presented in LeCun's [A Path Towards Autonomous Machine Intelligence](220627_A_Path_Towards_Autonomous_Machine_Intelligence.md) (2022), while differing in that Chollet proposes discrete program search rather than JEPA as the alternative.

- **prev** [On the Measure of Intelligence](191105_On_The_Measure_Of_Intelligence.md) · 191105
- **prev** [Scaling Laws for Neural Language Models](200123_Scaling_Laws_For_Neural_Language_Models.md) · 200123
- **prev** [Training Compute-Optimal Large Language Models](220329_Training_Compute_Optimal_Large_Language_Models.md) · 220329
- **prev** [A Path Towards Autonomous Machine Intelligence](220627_A_Path_Towards_Autonomous_Machine_Intelligence.md) · 220627
- **prev** [Ilya Sutskever — Why next-token prediction could surpass human intelligence](230327_ilya_sutskever_next_token_prediction_surpass_human_intelligence.md) · 230327
- **prev** [Yann LeCun: Meta AI, Open Source, Limits of LLMs, AGI & the Future of AI](240307_yann_lecun_meta_ai_limits_llms_agi_lex_fridman.md) · 240307
- **prev** [Sholto Douglas & Trenton Bricken — How LLMs actually think](240328_sholto_douglas_trenton_bricken_how_llms_actually_think.md) · 240328
- **next** [Machines of Loving Grace: How AI Could Transform the World for the Better](241011_blog_machines_of_loving_grace_dario_amodei.md) · 241011
- **next** [AMA: career advice given AGI, how I research ft. Sholto & Trenton](250325_blog_ama_career_advice_given_agi_dwarkesh.md) · 250325
- **next** [Emergence is Overrated: AGI as an Archipelago of Experts](260309_Emergence_Is_Overrated_AGI_As_Archipelago_Of_Experts.md) · 260309
- **next** [Terence Tao – Kepler, Newton, and the true nature of mathematical discovery](260320_Blog_Terence_Tao_Kepler_Newton_True_Nature_Mathematical_Discovery.md) · 260320
- **next** [Eric Jang – Building AlphaGo from scratch](260515_Blog_Eric_Jang_Building_AlphaGo_From_Scratch.md) · 260515

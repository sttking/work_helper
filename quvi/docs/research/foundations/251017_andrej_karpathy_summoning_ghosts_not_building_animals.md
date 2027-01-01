# Andrej Karpathy — "We're summoning ghosts, not building animals"

**Source** Dwarkesh Podcast · 2025-10-17 · [original](https://www.youtube.com/watch?v=lXUZvyajciY) · Dwarkesh Patel (Dwarkesh Podcast)
**Difficulty** L3 · **Verdict** CORE

## Summary
- LLMs are not animals built by evolution but ghosts imitating internet documents, and pre-training is "crappy evolution" — the feasible path, since we cannot rerun evolution.
- RL is sucking supervision through a straw: one bit of final reward reweights a whole trajectory, and process supervision via an LLM judge just invites adversarial examples.
- Frontier models mostly memorize; the target is a billion-parameter cognitive core, reached over a decade of agents and a self-driving-style march of nines.

## Progression
Building on 「Why I don't think AGI is right around the corner (250801)」, which identified the absence of continual learning as AGI's core bottleneck and analyzed the AGI timeline as lognormal, this post diagnoses LLMs' excessive memorization and offers the "cognitive core" as the remedy. It demonstrates the potential and limits of in-context learning through the self-driving "march of nines" experience, and extends to the outlook that agent progress is a gradual automation absorbed into the GDP growth curve. Five months later, in [「Skill Issue: Karpathy on Code Agents, AutoResearch, and the Loopy Era of AI」(260320)](260320_blog_karpathy_code_agents_auto_research_loopy_era_ai.md), the same speaker develops the "cognitive core" vision into model speciation and reports the actual experience of mastering coding agents (the 80/20 reversal, managing parallel agents).

- **prev** [Intriguing properties of neural networks](131221_Intriguing_Properties_Of_Neural_Networks.md) · 131221
- **prev** [Software 2.0](171111_blog_software_2_0_andrej_karpathy.md) · 171111
- **prev** [Yoshua Bengio: Deep Learning](181020_yoshua_bengio_deep_learning_lex_fridman.md) · 181020
- **prev** [Andrej Karpathy: Tesla AI, Self-Driving, Optimus, Aliens, and AGI](221029_andrej_karpathy_tesla_ai_self_driving_optimus_agi_lex_fridman.md) · 221029
- **prev** [Ilya Sutskever — Why next-token prediction could surpass human intelligence](230327_ilya_sutskever_next_token_prediction_surpass_human_intelligence.md) · 230327
- **prev** [State of GPT](230523_andrej_karpathy_state_of_gpt.md) · 230523
- **prev** [Yann LeCun: Meta AI, Open Source, Limits of LLMs, AGI & the Future of AI](240307_yann_lecun_meta_ai_limits_llms_agi_lex_fridman.md) · 240307
- **prev** [Sholto Douglas & Trenton Bricken — How LLMs actually think](240328_sholto_douglas_trenton_bricken_how_llms_actually_think.md) · 240328
- **prev** [John Schulman: Reasoning, RLHF, & Plan for 2027 AGI](240515_john_schulman_reasoning_rlhf_plan_for_agi.md) · 240515
- **prev** [Scaling Monosemanticity: Extracting Interpretable Features from Claude 3 Sonnet](240521_blog_scaling_monosemanticity_anthropic.md) · 240521
- **prev** [Jeff Dean & Noam Shazeer — 25 years at Google: from PageRank to AGI](250212_jeff_dean_noam_shazeer_25_years_google_pagerank_to_agi.md) · 250212
- **prev** [AMA: career advice given AGI, how I research ft. Sholto & Trenton](250325_blog_ama_career_advice_given_agi_dwarkesh.md) · 250325
- **prev** [Software Is Changing (Again)](250617_andrej_karpathy_software_is_changing_again.md) · 250617
- **prev** [Interpretability: Understanding how AI models think](250815_anthropic_interpretability_understanding_how_ai_models_think.md) · 250815
- **prev** [Richard Sutton – Father of RL thinks LLMs are a dead end](250926_richard_sutton_rl_llms_dead_end_dwarkesh.md) · 250926
- **next** [Ilya Sutskever – We're moving from the age of scaling to the age of research](251125_ilya_sutskever_age_of_scaling_to_age_of_research.md) · 251125
- **next** [Adam Marblestone – AI is missing something fundamental about the brain](251230_adam_marblestone_ai_missing_something_fundamental_brain.md) · 251230
- **next** [AI's Research Frontier: Memory, World Models, & Planning — With Joelle Pineau](260206_joelle_pineau_ai_research_frontier_memory_world_models_planning.md) · 260206
- **next** [Training as we know it might end](260208_Training_As_We_Know_It_Will_End.md) · 260208
- **next** [A Realistic AI Timeline](260208_blog_realistic_ai_timeline_vintage_data.md) · 260208
- **next** [Dario Amodei — Near the End of the Exponential](260213_dario_amodei_near_end_of_exponential.md) · 260213
- **next** ['The Karpathy Loop': Former OpenAI researcher's autonomous agents ran 700 experiments in 2 days—and gave a glimpse of where AI is heading](260317_blog_the_karpathy_loop_autonomous_agents_700_experiments.md) · 260317
- **next** [Skill Issue: Andrej Karpathy on Code Agents, AutoResearch, and the Loopy Era of AI](260320_blog_karpathy_code_agents_auto_research_loopy_era_ai.md) · 260320
- **see also** [The data black hole at the center of AI](260619_Blog_The_Data_Black_Hole_At_The_Center_Of_AI.md) · 260619

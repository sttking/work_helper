# Richard Sutton – Father of RL Thinks LLMs Are a Dead End

**Source** Dwarkesh Podcast · 2025-09-26 · [original](https://www.youtube.com/watch?v=21EYKqUsPfg) · Dwarkesh Patel (Dwarkesh Podcast), Richard Sutton (University of Alberta, Turing Award 2025)
**Difficulty** L4 · **Verdict** CORE

## Summary
- Sutton's charge is that LLMs predict what a person would say, not what happens in the world; with no goal there is no ground truth, and so no continual learning.
- His alternative is the experiential paradigm — learning from the lifelong sensation→action→reward stream — built as a four-part agent: policy, value function, perception, transition model.
- Whether LLMs count as a case of his own Bitter Lesson he leaves open as a sociological question, but he expects experience-based systems to supersede them.

## Progression
This post is the starting point of the AF(blog)-2 progression. It fundamentally critiques the paradigm through the logical chain "no goal → no ground truth → no continual learning," and offers as alternatives the experiential paradigm — learning directly from the sensation→action→reward stream — and the 4-part agent model. Later, [「Ilya Sutskever – We're moving from the age of scaling to the age of research」](251125_ilya_sutskever_age_of_scaling_to_age_of_research.md) shares the same problem framing of continual learning + generalization, declaring the end of the scaling era and a return to the era of research, and [「Adam Marblestone – AI is missing something fundamental about the brain」](251230_adam_marblestone_ai_missing_something_fundamental_brain.md) presents a neuroscientific alternative in the brain's Steering Subsystem and value function. The written antecedent of this interview is [「Welcome to the Era of Experience」(250426)](250426_welcome_to_the_era_of_experience.md), the position paper Sutton co-authored with David Silver five months earlier — this episode restates its four dimensions (Streams / Actions / Rewards / World Models) as the experiential paradigm plus the 4-part agent model, and adds the LLM critique the paper leaves implicit. Against it, [「Łukasz Kaiser — The Brain Behind OpenAI & Google」(251218)](251218_lukasz_kaiser_transformer_reasoning_models_openai.md) rebuts that reasoning models are a fundamentally different model class rather than a dead end, and [「Dario Amodei — We are near the end of the exponential」(260213)](260213_dario_amodei_near_end_of_exponential.md) is the line's rival camp: it grants the Bitter Lesson framing but holds that continual learning may simply be unnecessary, since pre-training generalization plus million-token in-context learning absorbs most on-the-job learning.

- **prev** [Yoshua Bengio: Deep Learning](181020_yoshua_bengio_deep_learning_lex_fridman.md) · 181020
- **prev** [The Bitter Lesson](190313_blog_the_bitter_lesson_rich_sutton.md) · 190313
- **prev** [Reward is Enough](210601_Reward_Is_Enough.md) · 210601
- **prev** [Andrej Karpathy: Tesla AI, Self-Driving, Optimus, Aliens, and AGI](221029_andrej_karpathy_tesla_ai_self_driving_optimus_agi_lex_fridman.md) · 221029
- **prev** [Yann LeCun: Meta AI, Open Source, Limits of LLMs, AGI & the Future of AI](240307_yann_lecun_meta_ai_limits_llms_agi_lex_fridman.md) · 240307
- **prev** [Scaling Test Time Compute to Multi-Agent Civilizations — Noam Brown](250619_noam_brown_scaling_test_time_compute_multi_agent.md) · 250619
- **prev** [Welcome to the Era of Experience](250426_welcome_to_the_era_of_experience.md) · 250426 — Interview form of the same Silver/Sutton thesis; 250426 names Sutton's 4-part agent model (policy/value/perception/transition) verbatim as unlinked text
- **next** [Andrej Karpathy — "We're summoning ghosts, not building animals"](251017_andrej_karpathy_summoning_ghosts_not_building_animals.md) · 251017
- **next** [Ilya Sutskever – We're moving from the age of scaling to the age of research](251125_ilya_sutskever_age_of_scaling_to_age_of_research.md) · 251125
- **next** [Łukasz Kaiser — The Brain Behind OpenAI & Google: Transformers, Reasoning Models, and the Path Forward](251218_lukasz_kaiser_transformer_reasoning_models_openai.md) · 251218 — AF(blog)-2 member skipped by the origin doc's Progression; reasoning-models-as-different-model-class rebuttal
- **next** [Adam Marblestone – AI is missing something fundamental about the brain](251230_adam_marblestone_ai_missing_something_fundamental_brain.md) · 251230
- **next** [AI's Research Frontier: Memory, World Models, & Planning — With Joelle Pineau](260206_joelle_pineau_ai_research_frontier_memory_world_models_planning.md) · 260206
- **next** [A Realistic AI Timeline](260208_blog_realistic_ai_timeline_vintage_data.md) · 260208
- **next** [A 7-hour marathon interview with Saining Xie: World Models, AMI Labs, Yann LeCun, Fei-Fei Li, and 42](260315_blog_saining_xie_world_models_ami_labs_representation_learning.md) · 260315
- **next** [Why AI systems don't learn and what to do about it: Lessons on autonomous learning from cognitive science](260316_Why_AI_Systems_Dont_Learn_And_What_To_Do_About_It.md) · 260316
- **next** [Rich Sutton and Khurram Javed: Why AI Models Stop Learning, and How to Start It Again](260818_Blog_Why_AI_Models_Stop_Learning_And_How_To_Start_It_Again_Sutton_Javed.md) · 260818 — Same author, one year on: the Dwarkesh critique's open 'how' is answered here with step-size optimization + generate-and-test
- **rival** [Dario Amodei — Near the End of the Exponential](260213_dario_amodei_near_end_of_exponential.md) · 260213 — 260213 names Sutton's LLM skepticism as plain text and denies AF(blog)-2's premise: continual learning may be unnecessary
- **rival** [What's Next After RLHF? — Diogo Almeida, TypeSafe AI](260731_Blog_Whats_Next_After_RLHF_Diogo_Almeida.md) · 260731 — both reject the current paradigm but locate the fault differently — Sutton in the absence of experience, Almeida in the post-training objective (pre-training kept)
- **rival** [Intelligence + Continual Learning = Expertise — Yu Su, NeoCognition](260812_Blog_Intelligence_Continual_Learning_Expertise_Yu_Su_NeoCognition.md) · 260812 — Same diagnosis of the missing axis, opposite prescription: Sutton discards the LLM paradigm, Yu Su keeps frontier models and adds expertise beside them
- **peer** [AI Pioneer Jürgen Schmidhuber: AI Already Feels Pain, Loves, and Is Self-Aware](260715_Blog_Jurgen_Schmidhuber_AI_Feels_Pain_Loves_Self_Aware.md) · 260715
- **see also** [The next big breakthrough will be AIs learning on the job](260626_Blog_The_Next_Big_Breakthrough_Will_Be_AIs_Learning_On_The_Job.md) · 260626

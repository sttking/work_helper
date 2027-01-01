# Constitutional AI: Harmlessness from AI Feedback

**Source** arXiv preprint (Anthropic) · 2022-12-15 · [original](https://arxiv.org/abs/2212.08073) · Yuntao Bai, Saurav Kadavath, Sandipan Kundu, Amanda Askell, Jackson Kernion, Andy Jones, Anna Chen, Anna Goldie, Azalia Mirhoseini, Cameron McKinnon, Carol Chen, Catherine Olsson, Christopher Olah, Danny Hernandez, Dawn Drain, Deep Ganguli, Dustin Li, Eli Tyre, Ethan Perez, Jamie Kerr, Jared Kaplan, Jeffrey Ladish, Joshua Landau, Kamal Ndousse, Kamilė Lukošiūtė, Liane Lovitt, Michael Sellitto, Nelson Elhage, Nicholas Schiefer, Noemí Mercado, Nova DasSarma, Robert Lasenby, Robin Larson, Sam Ringer, Scott Johnston, Shauna Kravec, Sheer El Showk, Stanislav Fort, Tamera Lanham, Timothy Telleen-Lawton, Tom Brown, Tom Henighan, Tristan Hume, Sam McCandlish, Jared Kaplan, Dario Amodei, Chris Olah (Anthropic)
**Difficulty** L3 · **Verdict** CORE

## Abstract

**To remove the dependence on human labelers in the RLHF pipeline of [Training language models to follow instructions with human feedback (220304)](220304_Training_Language_Models_To_Follow_Instructions_With_Human_Feedback.md)**, this paper presents a method for **training a harmless AI assistant** without human labelers providing feedback directly on harmful outputs. The core is a two-phase training process that leverages a "constitution" — a set of natural-language principles. **Phase 1 (Supervised Learning)**: the model critiques and revises its own harmful responses according to the constitutional principles, generating SL training data. **Phase 2 (RL from AI Feedback, RLAIF)**: the AI judges the preference between response pairs based on the constitutional principles, and this is used to train a reward model for RL. As a result, helpfulness and harmlessness are achieved simultaneously without humans having to evaluate harmful outputs directly, and compared to standard RLHF it produces **more transparent responses with less evasion (evasive refusal)**.

## Progression
- **prev** [Language Models are Few-Shot Learners](200528_Language_Models_Are_Few_Shot_Learners.md) · 200528
- **prev** [Chain-of-Thought Prompting Elicits Reasoning in Large Language Models](220128_Chain_Of_Thought_Prompting_Elicits_Reasoning.md) · 220128
- **prev** [Training language models to follow instructions with human feedback](220304_Training_Language_Models_To_Follow_Instructions_With_Human_Feedback.md) · 220304
- **prev** [Deep Reinforcement Learning from Human Preferences](170612_Deep_Reinforcement_Learning_From_Human_Preferences.md) · 170612
- **next** [State of GPT](230523_andrej_karpathy_state_of_gpt.md) · 230523
- **next** [Llama 2: Open Foundation and Fine-Tuned Chat Models](230718_Llama_2_Open_Foundation_And_Fine_Tuned_Chat_Models.md) · 230718
- **next** [Alignment Faking in Large Language Models](241218_Alignment_Faking_In_Large_Language_Models.md) · 241218
- **next** [Building Anthropic | A conversation with our co-founders](241220_blog_building_anthropic_conversation_co_founders.md) · 241220
- **next** [Interpretability: Understanding how AI models think](250815_anthropic_interpretability_understanding_how_ai_models_think.md) · 250815
- **next** [Weak-to-Strong Generalization: Eliciting Strong Capabilities With Weak Supervision](231214_Weak_To_Strong_Generalization_Eliciting_Strong_Capabilities_With_Weak_Supervision.md) · 231214 — AF(paper)-3 alignment chain: RLAIF step preceding weak-to-strong; named in paradigm-impact prose + differentiation table
- **rival** [Superintelligent Agents Pose Catastrophic Risks: Can Scientist AI Offer a Safer Path?](250221_Superintelligent_Agents_Pose_Catastrophic_Risks_Scientist_AI.md) · 250221 — 250221's differentiation table rejects the Constitutional-AI premise: it removes the action capability itself rather than correcting behavior inside the agent framework

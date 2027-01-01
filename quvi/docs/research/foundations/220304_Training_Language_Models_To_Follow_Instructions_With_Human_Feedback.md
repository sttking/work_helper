# Training language models to follow instructions with human feedback

**Source** NeurIPS 2022 · 2022-03-04 · [original](https://arxiv.org/abs/2203.02155) · Long Ouyang, Jeff Wu, Xu Jiang, Diogo Almeida, Carroll L. Wainwright, Pamela Mishkin, Chong Zhang, Sandhini Agarwal, Katarina Slama, Alex Ray, John Schulman, Jacob Hilton, Fraser Kelton, Luke Miller, Maddie Simens, Amanda Askell, Peter Welinder, Paul Christiano, Jan Leike, Ryan Lowe (OpenAI)
**Difficulty** L4 · **Verdict** STAR

## Abstract

Making large language models larger does not make them better at following user intent. They may instead generate false information, harmful outputs, or unhelpful answers. This paper presents a [**reinforcement learning from human feedback (RLHF) (170612)**](170612_Deep_Reinforcement_Learning_From_Human_Preferences.md) pipeline to align language models with user intent. It performs supervised fine-tuning on labeler-written demonstration data, then trains a reward model on comparison data, and optimizes the policy with PPO. **A 1.3B-parameter InstructGPT is preferred over the 175B GPT-3**, achieving both improved truthfulness and reduced harmful output.

## Progression
- **prev** [Language Models are Few-Shot Learners](200528_Language_Models_Are_Few_Shot_Learners.md) · 200528
- **prev** [Chain-of-Thought Prompting Elicits Reasoning in Large Language Models](220128_Chain_Of_Thought_Prompting_Elicits_Reasoning.md) · 220128
- **prev** [Deep Reinforcement Learning from Human Preferences](170612_Deep_Reinforcement_Learning_From_Human_Preferences.md) · 170612
- **next** [Constitutional AI: Harmlessness from AI Feedback](221215_Constitutional_AI_Harmlessness_From_AI_Feedback.md) · 221215
- **next** [GPT-4 Technical Report](230315_GPT4_Technical_Report.md) · 230315
- **next** [State of GPT](230523_andrej_karpathy_state_of_gpt.md) · 230523
- **next** [Llama 2: Open Foundation and Fine-Tuned Chat Models](230718_Llama_2_Open_Foundation_And_Fine_Tuned_Chat_Models.md) · 230718
- **next** [John Schulman: Reasoning, RLHF, & Plan for 2027 AGI](240515_john_schulman_reasoning_rlhf_plan_for_agi.md) · 240515
- **next** [Alignment Faking in Large Language Models](241218_Alignment_Faking_In_Large_Language_Models.md) · 241218
- **next** [DeepSeek-R1: Incentivizing Reasoning Capability in LLMs via Reinforcement Learning](250122_DeepSeek_R1_Incentivizing_Reasoning_Capability_In_LLMs_Via_RL.md) · 250122
- **next** [What's Next After RLHF? — Diogo Almeida, TypeSafe AI](260731_Blog_Whats_Next_After_RLHF_Diogo_Almeida.md) · 260731 — insider critique of the RLHF objective the speaker co-authored: preference optimization as the cause of the assistance ceiling

# State of GPT

**Source** Microsoft Build 2023 (Andrej Karpathy) · 2023-05-23 · [original](https://www.youtube.com/watch?v=bZQun8Y4L2A) · Andrej Karpathy (Microsoft Build 2023, session `BRK216HFS`; channel: Microsoft Developer)
**Difficulty** L2 · **Verdict** CORE

## Summary
- Karpathy dissects the whole GPT assistant recipe as four serial stages, each with its own dataset and resulting model: pretraining, SFT, reward modeling, reinforcement learning.
- The base model is a document completer; everything that makes it an assistant is a thin finetuning tail on a pretraining stage that consumes 99% of the compute.
- Because the Transformer is a token simulator with no inner monologue, self-reflection, or tools, prompt engineering exists to fill that cognitive gap.

## Progression
A follow-up to [Andrej Karpathy: Tesla AI, Self-Driving, Optimus, Aliens, and AGI](221029_andrej_karpathy_tesla_ai_self_driving_optimus_agi_lex_fridman.md) (2022 Lex Fridman), in which Karpathy defined the Transformer as a "general-purpose computer" and conceptually introduced Software 2.0. Six months later, after the launch of ChatGPT, this talk shifts from concepts to a concrete training pipeline and practical usage, becoming the reference point that first systematically explained the pretraining → SFT → RLHF sequence to a general audience. In [Ilya Sutskever — Why next-token prediction could surpass human intelligence](230327_ilya_sutskever_next_token_prediction_surpass_human_intelligence.md) (2023-03), Sutskever claimed that "RLHF is 99% of AI," and here Karpathy unpacks it into a concrete mechanism (reward model → policy optimization).

- **prev** [Chain-of-Thought Prompting Elicits Reasoning in Large Language Models](220128_Chain_Of_Thought_Prompting_Elicits_Reasoning.md) · 220128
- **prev** [Training language models to follow instructions with human feedback](220304_Training_Language_Models_To_Follow_Instructions_With_Human_Feedback.md) · 220304
- **prev** [Tree of Thoughts: Deliberate Problem Solving with Large Language Models](230517_Tree_Of_Thoughts_Deliberate_Problem_Solving.md) · 230517
- **prev** [Improving Language Understanding by Generative Pre-Training](180611_Improving_Language_Understanding_Generative_Pre_Training.md) · 180611
- **prev** [Large Language Models are Zero-Shot Reasoners](220524_Large_Language_Models_Are_Zero_Shot_Reasoners.md) · 220524
- **prev** [Emergent Abilities of Large Language Models](220615_Emergent_Abilities_Of_Large_Language_Models.md) · 220615
- **prev** [Andrej Karpathy: Tesla AI, Self-Driving, Optimus, Aliens, and AGI](221029_andrej_karpathy_tesla_ai_self_driving_optimus_agi_lex_fridman.md) · 221029
- **prev** [Constitutional AI: Harmlessness from AI Feedback](221215_Constitutional_AI_Harmlessness_From_AI_Feedback.md) · 221215
- **prev** [Ilya Sutskever — Why next-token prediction could surpass human intelligence](230327_ilya_sutskever_next_token_prediction_surpass_human_intelligence.md) · 230327
- **next** [John Schulman: Reasoning, RLHF, & Plan for 2027 AGI](240515_john_schulman_reasoning_rlhf_plan_for_agi.md) · 240515
- **next** [Software Is Changing (Again)](250617_andrej_karpathy_software_is_changing_again.md) · 250617
- **next** [Andrej Karpathy — "We're summoning ghosts, not building animals"](251017_andrej_karpathy_summoning_ghosts_not_building_animals.md) · 251017

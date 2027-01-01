# RFT, DPO, SFT: Fine-tuning with OpenAI

**Source** AI Engineer (OpenAI) · 2025-06-23 · [original](https://www.youtube.com/watch?v=JfaLQqfXqPA) · AI Engineer (Ilan Bigio — OpenAI)
**Difficulty** L2 · **Verdict** CORE

## Summary
- OpenAI's three fine-tuning methods differ in what they learn, not merely how they train: SFT an input-output mapping, DPO a delta between preferred and dispreferred, RFT reasoning itself.
- That difference is the selection rule, and the branches do not chain — SFT and DPO serve non-reasoning models, RFT only reasoning ones, so the model family forecloses the other branch.
- Fine-tuning is the wrong tool for knowledge and the wrong first move: exhaust prompt engineering, keep facts in the context, and touch weights only once the prompt stops improving.

## Progression
Following [「Is Fine-Tuning Still Valuable?」](240327_Is_Fine_Tuning_Still_Valuable.md), which establishes the prerequisites of fine-tuning (an eval system) and the prompt-first approach, and [「10 Foot Guns in Fine-Tuning and Few-Shots」](250122_10_Foot_Guns_In_Fine_Tuning_And_Few_Shots.md), which systematizes 10 practical pitfalls, this workshop provides practical selection criteria by **having the same presenter directly compare the OpenAI platform's three fine-tuning methods alongside cases**. Unlike 「Everything you need to know about Fine-tuning and Merging LLMs」, which comprehensively surveys SFT/DPO/LoRA/QLoRA techniques, this talk **adds RFT (reinforcement fine-tuning) and clearly separates what each method learns (mapping vs delta vs reasoning)**. Where 240327 argues *whether* to fine-tune at all and the other two argue *how* — pitfalls (250122) and technique inventory (240925) — this workshop is the first in the line to place RFT alongside SFT/DPO and hand over **a decision framework for when to choose which method** — grader design, the 40-80-example regime, and the single-turn constraint.

- **prev** [LoRA: Low-Rank Adaptation of Large Language Models](210617_LoRA_Low_Rank_Adaptation_Of_Large_Language_Models.md) · 210617
- **prev** [Is Fine-Tuning Still Valuable?](240327_Is_Fine_Tuning_Still_Valuable.md) · 240327
- **prev** [10 Foot Guns in Fine-Tuning and Few-Shots](250122_10_Foot_Guns_In_Fine_Tuning_And_Few_Shots.md) · 250122
- **next** [Agent Reinforcement Fine-Tuning](251209_openai_agent_reinforcement_fine_tuning.md) · 251209
- **next** [InfoSFT: Learn More and Forget Less with Information-Aware Token Weighting](260514_Paper_InfoSFT_Learn_More_Forget_Less_Information_Aware_Token_Weighting.md) · 260514
- **peer** [Post-Training is About States, Not Tokens: A State Distribution View of SFT, RL, and On-Policy Distillation](260521_Paper_Post_Training_About_States_Not_Tokens_State_Distribution_View.md) · 260521
- **see also** [Data and Environment Curation for Post-Training LLMs — Mahesh Sathiamoorthy, Bespoke Labs](260731_Blog_Data_And_Environment_Curation_For_Post_Training_LLMs_Mahesh_Sathiamoorthy.md) · 260731

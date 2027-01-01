# User Preference Modeling for Conversational LLM Agents: Weak Rewards from Retrieval-Augmented Interaction

**Source** arXiv preprint · 2026-03-21 · [original](https://arxiv.org/abs/2603.20939) · Yuren Hao, Shuhaib Mehri, ChengXiang Zhai, Dilek Hakkani-Tür
**Difficulty** L2 · **Verdict** CORE

## Abstract

To solve the problem of users having to repeat their preferences every time in multi-session conversations, the paper proposes Vector-Adapted Retrieval Scoring (VARS). VARS is a pipeline-agnostic framework that, on top of a frozen backbone (chat LLM, embedding model, reranker), learns per-user long-term/short-term dual vectors in a shared preference space and uses these vectors to grant a user-aware bonus to retrieval scoring. It updates online from weak interaction feedback alone (keyword-based scalar rewards) without model fine-tuning, and on the MultiSessionCollab benchmark (60 profiles × 60 sessions) achieves a -2.4pp timeout rate and -13.9 tokens of user effort while maintaining task success.

## Progression
- **next** [ConvApparel: Measuring and bridging the realism gap in user simulators](../agent_evaluation/260409_Blog_ConvApparel_User_Simulator_Realism_Gap.md) · 260409
- **next** [PRISM-X: Experiments on Personalised Fine-Tuning with Human and Simulated Users](../model_training/260513_Paper_PRISM_X_Personalised_Fine_Tuning_Human_Simulated_Users.md) · 260513
- **see also** [InfoMem: Training Long-Context Memory Agents with Answer-Conditioned Information Gain](260602_Paper_InfoMem_Training_Long_Context_Memory_Agents_With_Answer_Conditioned_Information_Gain.md) · 260602

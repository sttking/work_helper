# AgentTuning: Enabling Generalized Agent Abilities for LLMs

**Source** arXiv preprint · 2023-10-19 · [original](https://arxiv.org/abs/2310.12823) · Aohan Zeng, Mingdao Liu, Rui Lu, Bowen Wang, Xiao Liu, Yuxiao Dong, Jie Tang (Tsinghua University)
**Difficulty** L2 · **Verdict** CORE

## Abstract

Open-source language models show potential across various tasks, but when functioning as **agents** that handle complex real-world problems, they lag behind commercial models like ChatGPT and GPT-4. Agent tasks require comprehensively managing planning, memory, and tool use, and demand both specialized prompting and a capable model. Prior work focused on prompting techniques for specific agent tasks, but research on **improving agent ability without harming general ability** is limited. This work proposes a method to improve agent performance through instruction tuning that mixes **AgentInstruct** (a dataset of agent-interaction trajectories) with general-domain data. It builds the **AgentLM** model family based on [Llama 2 (230718)](../foundations/230718_Llama_2_Open_Foundation_And_Fine_Tuned_Chat_Models.md), showing that the 70B variant achieves **GPT-3.5-turbo-level performance** on new agent tasks not used in training.

## Progression
- **prev** [Llama 2: Open Foundation and Fine-Tuned Chat Models](../foundations/230718_Llama_2_Open_Foundation_And_Fine_Tuned_Chat_Models.md) · 230718
- **prev** [LoRA: Low-Rank Adaptation of Large Language Models](210617_LoRA_Low_Rank_Adaptation_Of_Large_Language_Models.md) · 210617 — AgentTuning differentiates: full FT on agent trajectories vs LoRA task-specific adapters
- **prev** [Toolformer: Language Models Can Teach Themselves to Use Tools](../agent_engineering/230209_Toolformer_Language_Models_Teach_Themselves_To_Use_Tools.md) · 230209 — AgentTuning differentiates: composite agent behavior across 6 envs vs Toolformer single-tool
- **prev** [ReAct: Synergizing Reasoning and Acting in Language Models](../agent_engineering/221006_ReAct_Reasoning_And_Acting.md) · 221006 — AgentTuning internalizes at weight level what ReAct achieved by prompting
- **next** [AgenticAI-DialogGen: Topic-Guided Conversation Generation for Fine-Tuning and Evaluating Short- and Long-Term Memories of LLMs](260414_AgenticAI_DialogGen_Topic_Guided_Conversation_Generation.md) · 260414

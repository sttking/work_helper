# Agent Reinforcement Fine-Tuning

**Source** AI Engineer · 2025-12-09 · [original](https://www.youtube.com/watch?v=p1CmPZ2j6Lk) · AI Engineer, Will Hang & Cathy Zhou (OpenAI)
**Difficulty** L3 · **Verdict** CORE

## Summary
- Agent RFT is the first OpenAI product that lets a model touch the external world during training — calling the customer's real tools through a public endpoint, with weights updated on a custom reward.
- It sits at the top of an optimization hierarchy (prompt, then task, then RFT) and is sample-efficient enough to succeed at ten examples, so it is a last resort rather than a first move.
- Four customer engagements reduce to four principles: unambiguous task definition, training data mirroring production traffic, exploration variance, and a reward function nobody can hack.

## Progression
This post positions itself as the commercial implementation of the RL-based tool-use learning proposed by **ToolRL** (250416). Where ToolRL established the academic recipe for tool-use RL with GRPO + multi-dimensional rewards, Agent RFT commercializes it with the production infrastructure of **real tool calls through a public endpoint + custom rewards**. In addition, **Reinforcement Fine-Tuning Amazon Nova** (260226) implements the same paradigm (RFT) within the AWS ecosystem, forming an **RFT-as-a-Service** competitive landscape alongside Agent RFT.

- **prev** [RFT, DPO, SFT: Fine-tuning with OpenAI](250623_blog_rft_dpo_sft_finetuning_with_openai.md) · 250623
- **next** [Reinforcement Fine-Tuning for Amazon Nova](260226_Reinforcement_Fine_Tuning_Amazon_Nova.md) · 260226
- **peer** [Mastering Agentic Techniques: AI Agent Reinforcement Learning](260701_Blog_Mastering_Agentic_Techniques_Ai_Agent_Reinforcement_Learning.md) · 260701

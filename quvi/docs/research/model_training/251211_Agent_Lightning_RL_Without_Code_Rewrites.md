# Agent Lightning: Adding Reinforcement Learning to AI Agents Without Code Rewrites

**Source** Microsoft Research · 2025-12-11 · [original](https://www.microsoft.com/en-us/research/blog/agent-lightning-adding-reinforcement-learning-to-ai-agents-without-code-rewrites/) · Microsoft Research Asia – Shanghai (Xufang Luo, Yuge Zhang, Zhiyuan He, Zilong Wang, Dongsheng Li, Luna K. Qiu, Yuqing Yang)
**Difficulty** L4 · **Verdict** CORE

## Summary
- Agent Lightning adds reinforcement learning to an existing agent without a rewrite, using middleware that decouples agent execution from model training.
- A unified data interface turns any agent run into standard state-action-transition records, so heterogeneous frameworks need no task-specific adaptation to be trainable.
- LightningRL assigns credit per LLM request, decomposing a long multi-step trajectory into independent transitions that off-the-shelf single-step PPO/GRPO can consume.

## Progression
Where [Actual LLM Agents Are Coming](250311_Actual_LLM_Agents_Are_Coming.md) predicted the paradigm of training agents with GRPO-based RL, this article presents a concrete framework that realizes that vision — a practical solution for attaching RL to existing agent code with minimal intrusion.

- **prev** [Actual LLM Agents Are Coming](250311_Actual_LLM_Agents_Are_Coming.md) · 250311 — AA-3: RL middleware with no code rewrite realizes 250311's GRPO+verifier recipe
- **next** [SLEA-RL: Step-Level Experience Augmented Reinforcement Learning for Multi-Turn Agentic Training](260318_SLEA_RL_Step_Level_Experience_Augmented_RL.md) · 260318
- **peer** [Spreadsheet-RL: Advancing Large Language Model Agents on Realistic Spreadsheet Tasks via Reinforcement Learning](260522_Paper_Spreadsheet_RL_Advancing_LLM_Agents_Realistic_Spreadsheet_Tasks_RL.md) · 260522

# Graph-Reward-SQL: Execution-Free Reinforcement Learning for Text-to-SQL via Graph Matching and Stepwise Reward

**Source** arXiv · 2025-05-12 · [original](https://arxiv.org/abs/2505.12380) · Han Weng, Longjie Cui, Yi Zhan (Beijing University of Posts and Telecommunications), Puzhen Wu, Boyi Liu, Yuanfeng Song, Dun Zeng, Yingxiang Yang, Qianru Zhang, Xiaoming Yin, Yang Sun, Xing Chen (ByteDance), Dong Huang (National University of Singapore)
**Difficulty** L3 · **Verdict** CORE

## Abstract

In Text-to-SQL RL, the reward model usually relies on either **execution-based** (DB execution cost) or **LLM-based Bradley-Terry** (large-model GPU cost) signals. **[Reasoning-SQL(250329)](250329_Reasoning_SQL_RL_With_Partial_Rewards.md) introduced 5 SQL-specific partial rewards to mitigate the dense-signal problem, but the limitation remained that DB execution was still essential.** Graph-Reward-SQL proposes an **execution-free reward model** that **converts SQL into a Relational Operator Tree (ROT) graph** and evaluates the semantic similarity to the gold SQL with a lightweight Graph Matching Network (GMN, 3.99M parameters). It also provides intermediate supervision signals via **StepRTM**, a stepwise reward for CTE subqueries. GMNScore achieves performance on par with or better than execution reward while being **47x faster** than execution reward and using **112x less memory** than LLM-based reward.

## Progression
- **prev** [Reasoning-SQL: RL with SQL Tailored Partial Rewards](250329_Reasoning_SQL_RL_With_Partial_Rewards.md) · 250329
- **prev** [Reward-SQL: Boosting Text-to-SQL via Stepwise Reasoning and Process-Supervised Rewards](250504_Reward_SQL_Process_Supervised_Rewards_For_Text_to_SQL.md) · 250504 — 8 days apart, same CTE-step densification: learned PRM over Monte-Carlo-labeled execution outcomes vs execution-free ROT graph matching (StepRTM); Graph-Reward-SQL benchmarks directly against a 'Reward-SQL baseline' in its GRPO table
- **next** [Beyond Query-Level Comparison: Fine-Grained Reinforcement Learning for Text-to-SQL with Automated Interpretable Critiques](251127_Beyond_Query_Level_Fine_Grained_RL.md) · 251127
- **next** [Arctic-Text2SQL-R2: What It Takes to Beat Frontier Models on Enterprise SQL](260527_Blog_Arctic_Text2SQL_R2_Beat_Frontier_Models_Enterprise_SQL.md) · 260527
- **rival** [Reinforcement Learning without Ground-Truth Solutions can Improve LLMs](../model_training/260625_Paper_Reinforcement_Learning_Without_Ground_Truth_Solutions_Can_Improve_LLMs_RiVER.md) · 260625 — Execution-free (needs gold SQL) vs a label-free execution score — opposite sources of reward
- **rival** [ReEx-SQL: Reasoning with Execution-Aware RL for Text-to-SQL](250512_ReEx_SQL_Execution_Aware_RL_For_Text_to_SQL.md) · 250512 — posted the same day with opposite answers to how much execution Text-to-SQL RL needs: in-decode DB round-trips vs a 3.99M-param execution-free graph-matching reward

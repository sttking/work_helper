# ReEx-SQL: Reasoning with Execution-Aware Reinforcement Learning for Text-to-SQL

**Source** arXiv · 2025-05-12 · [original](https://arxiv.org/abs/2505.12768) · Yaxun Dai (Soochow University, IDEA intern), Wenxuan Xie (South China University of Technology), Xialie Zhuang (University of Chinese Academy of Sciences), Tianyu Yang (IDEA), Yiying Yang (IDEA), Haiqin Yang (IDEA), Yuhang Zhao (Alibaba DAMO Academy), Pingfu Chao (Soochow University), Wenhao Jiang (Guangdong Laboratory of AI and Digital Economy)
**Difficulty** L3 · **Verdict** CORE

## Abstract

Existing Text-to-SQL RL methods exploit execution feedback post-hoc, after SQL generation, but ReEx-SQL proposes an execution-aware reasoning paradigm that **dynamically interacts with the DB during the decoding process**. **The "post-hoc" methods it displaces are the dense-reward camp headed by [Reasoning-SQL (250329)](250329_Reasoning_SQL_RL_With_Partial_Rewards.md), whose five SQL-tailored partial rewards still score the query only once generation is complete; ReEx-SQL instead moves execution *inside* the decode, so the reward is no longer the only place execution enters the loop.** It uses a stepwise rollout strategy that executes intermediate SQL via structured markup tags and feeds the results back into the reasoning context. It also supports exploratory reasoning paths via **tree-based decoding**, cutting inference time by 51.9% while maintaining accuracy. With a **7B model**, it achieves Spider **88.8%** and BIRD **64.9%**.

## Progression
- **prev** [Robust Text-to-SQL Generation with Execution-Guided Decoding](180709_Execution_Guided_Decoding_Robust_Text_to_SQL.md) · 180709 — ReEx-SQL is the RL-internalized form of execution-guided decoding: 2018 executes partial SQL to prune beams, ReEx-SQL feeds execution results back as reasoning tokens the policy is trained on
- **prev** [Reasoning-SQL: RL with SQL Tailored Partial Rewards](250329_Reasoning_SQL_RL_With_Partial_Rewards.md) · 250329 — ReEx's Abstract names Reasoning-SQL's 5 post-hoc partial rewards as the camp it displaces by moving execution inside the decode
- **next** [CSC-SQL: Corrective Self-Consistency in Text-to-SQL via RL](250513_CSC_SQL_Corrective_Self_Consistency_Via_RL.md) · 250513
- **rival** [Graph-Reward-SQL: Execution-Free RL via Graph Matching and Stepwise Reward](250512_Graph_Reward_SQL_Execution_Free_RL_Via_Graph_Matching.md) · 250512 — posted the same day with opposite answers to how much execution Text-to-SQL RL needs: in-decode DB round-trips vs a 3.99M-param execution-free graph-matching reward
- **rival** [Arctic-Text2SQL-R1: Simple Rewards, Strong Reasoning in Text-to-SQL](250522_Arctic_Text2SQL_R1_Simple_Rewards_Strong_Reasoning.md) · 250522 — reward-complexity poles 10 days apart at identical 7B/BIRD-dev scale: multiple weighted rewards + in-decode execution (64.9 EX) vs execution-accuracy-only single-turn GRPO (68.9 EX)

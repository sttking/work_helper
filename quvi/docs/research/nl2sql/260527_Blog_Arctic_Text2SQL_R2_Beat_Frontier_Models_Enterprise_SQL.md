# Arctic-Text2SQL-R2: What It Takes to Beat Frontier Models on Enterprise SQL

**Source** Snowflake · 2026-05-27 · [original](https://www.snowflake.com/en/blog/engineering/enterprise-text-to-sql-arctic-r2/) · Lukasz Borchmann, Xiaodong Yu, Krzysztof Jankowski, Yite Wang, Gaurav Nuti, Zhewei Yao, Yuxiong He et al. (Snowflake AI Research)
**Difficulty** L3 · **Verdict** CORE

## Summary

- Arctic-Text2SQL-R2 is a Snowflake-dialect-specialized model that beats frontier systems on Snowflake's own enterprise Text-to-SQL HARD benchmark while being 30–150x smaller.
- Its thesis is model-system co-design: enterprise SQL is not solved by generic scale but by four axes together — mid-training, realistic data, precise reward, long-context RL infra.
- The two biggest changes over R1.5 are Snowflake-dominant mid-training and a collision-resistant execution reward that removes false positives where a wrong query returns the gold result.

## Progression
This post is the latest entry in the nl2sql collection's **Arctic-Text2SQL RL lineage**. [Arctic-Text2SQL-R1: Simple Rewards, Strong Reasoning (250522)](250522_Arctic_Text2SQL_R1_Simple_Rewards_Strong_Reasoning.md) showed that a 7B model can surpass a 70B one with just simple execution reward + GRPO, carrying the 32B to BIRD-test 71.83% and the #1 single-model slot. Next, [Real-Time Text2SQL Behind Snowflake Intelligence (251104)](251104_blog_snowflake_real_time_text_to_sql_intelligence.md) addressed R1.5 from a production-serving angle. R2 moves this lineage **from academic benchmarks (BIRD/Spider 2.0) to an enterprise dialect-native benchmark**, and is the step that directly reinforces the limit of "simple execution reward" (collision false-positives). On the reward-refinement line, it shares the same concern as [Reasoning-SQL: RL with Partial Rewards (250329)](250329_Reasoning_SQL_RL_With_Partial_Rewards.md), [Graph-Reward-SQL: Execution-Free RL (250512)](250512_Graph_Reward_SQL_Execution_Free_RL_Via_Graph_Matching.md), and [PaVeRL-SQL (250907)](250907_PaVeRL_SQL_Partial_Match_Rewards_Verbal_RL.md), but instead of partial/graph reward, R2 takes the direction of **correcting the reliability of the execution reward itself through data**.

- **prev** [Arctic-Text2SQL-R1: Simple Rewards, Strong Reasoning in Text-to-SQL](250522_Arctic_Text2SQL_R1_Simple_Rewards_Strong_Reasoning.md) · 250522 — The archetype of plain execution reward + GRPO
- **prev** [Smarter, Faster and Snowflake-Native: Real-Time Text2SQL Behind Snowflake Intelligence](251104_blog_snowflake_real_time_text_to_sql_intelligence.md) · 251104 — R1.5 production serving
- **prev** [Spider 2.0: Evaluating Language Models on Real-World Enterprise Text-to-SQL Workflows](241112_Spider_2_Evaluating_Real_World_Enterprise_Text_to_SQL.md) · 241112
- **prev** [A Practical Guide to Implementing Text-to-SQL LLMs in Enterprises](240130_blog_defog_practical_guide_enterprise_text_to_sql.md) · 240130
- **prev** [Graph-Reward-SQL: Execution-Free RL via Graph Matching and Stepwise Reward](250512_Graph_Reward_SQL_Execution_Free_RL_Via_Graph_Matching.md) · 250512
- **prev** [PaVeRL-SQL: Partial-Match Rewards and Verbal RL for Text-to-SQL](250907_PaVeRL_SQL_Partial_Match_Rewards_Verbal_RL.md) · 250907
- **next** [HybridDeepResearch: Enforcing Rigor Across SQL and Web Search for Enterprise Agents](260603_Blog_HybridDeepResearch_Enforcing_Rigor_Across_SQL_And_Web_Search.md) · 260603 — The Snowflake SQL-only enterprise accuracy line
- **peer** [Reasoning-SQL: RL with SQL Tailored Partial Rewards](250329_Reasoning_SQL_RL_With_Partial_Rewards.md) · 250329 · [Reinforcement Learning for LLM-based Event Forecasting](../model_training/260614_Paper_Reinforcement_Learning_For_LLM_Based_Event_Forecasting.md) · 260614

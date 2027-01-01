# Smarter, Faster and Snowflake-Native: Real-Time Text2SQL Behind Snowflake Intelligence

**Source** Snowflake · 2025-11-04 · [original](https://www.snowflake.com/en/engineering-blog/real-time-text-to-sql-snowflake-intelligence/) · Lukasz Borchmann, Gaurav Nuti, Aurick Qiao, Zhewei Yao, Yuxiong He (Snowflake AI Research)
**Difficulty** L2 · **Verdict** CORE

## Summary
- Snowflake AI Research developed Arctic-Text2SQL-R1.5 for real-time conversational analytics.
- To solve the latency general-purpose LLMs incur when generating SQL, it is a purpose-built model optimized for the Snowflake SQL dialect and data structures.
- It achieves a response speed suitable for real-time conversation while maintaining high accuracy, and operates as the core engine of Snowflake Intelligence.

## Progression
After Snowflake improved text-to-SQL accuracy with the ExCoT technique in [「Arctic Text2SQL: ExCoT for Execution-Guided Chain-of-Thought Optimization」(250402)](250402_Arctic_Text2SQL_ExCoT.md), and took #1 on the BIRD benchmark with reward-based reasoning enhancement in [「Arctic-Text2SQL-R1: Simple Rewards, Strong Reasoning in Text-to-SQL」(250522)](250522_Arctic_Text2SQL_R1_Simple_Rewards_Strong_Reasoning.md), this post shares the experience of deploying the latest version of the Arctic-Text2SQL series (R1.5) in a **production-grade real-time serving environment**. It is a post that shows the turning point of integrating research results into a product (Snowflake Intelligence).

- **prev** [Arctic Text2SQL: ExCoT for Execution-Guided Chain-of-Thought Optimization](250402_Arctic_Text2SQL_ExCoT.md) · 250402
- **prev** [Arctic-Text2SQL-R1: Simple Rewards, Strong Reasoning in Text-to-SQL](250522_Arctic_Text2SQL_R1_Simple_Rewards_Strong_Reasoning.md) · 250522
- **next** [Arctic-Text2SQL-R2: What It Takes to Beat Frontier Models on Enterprise SQL](260527_Blog_Arctic_Text2SQL_R2_Beat_Frontier_Models_Enterprise_SQL.md) · 260527 — R1.5 production serving

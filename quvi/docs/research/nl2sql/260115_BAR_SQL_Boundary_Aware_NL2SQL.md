# BAR-SQL: Boundary-Aware NL2SQL: Integrating Reliability through Hybrid Reward and Data Synthesis

**Source** arXiv · 2026-01-15 · [original](https://arxiv.org/abs/2601.10318) · Songsong Tian*, Kongsheng Zhuo*, Zhendong Wang* (Beijing University of Posts and Telecommunications), Rong Shen†, Shengtao Zhang†‡ (corresponding), Yong Wu† — Li Auto Inc. (Beijing), except Wang (BUPT). *co-first, †co-second
**Difficulty** L3 · **Verdict** CORE

## Abstract

Existing NL2SQL systems **evaluate only accuracy (capability)** and ignore the **reliability** essential in enterprise environments — refusing ambiguous queries, recognizing schema constraints, judging boundaries. **BAR-SQL** is a framework that integrates Seed Mutation data synthesis, Knowledge-Grounded Reasoning-based CoT generation, two-stage SFT + GRPO (RL) training, and Task-Conditioned Hybrid Reward. With a 1.7B model it achieves **91.48%** average accuracy on its own enterprise benchmark (Ent-SQL-Bench), substantially surpassing Claude 4.5 Sonnet (48.02%) and GPT-5 (46.01%).

## Progression
- **prev** [OmniSQL: Synthesizing High-quality Text-to-SQL Data at Scale](250304_OmniSQL_Synthesizing_Text_to_SQL_Data_At_Scale.md) · 250304
- **prev** [RubikSQL: Lifelong Learning Agentic KB as an Industrial NL2SQL System](250825_RubikSQL_Lifelong_Learning_Agentic_KB_For_Industrial_NL2SQL.md) · 250825
- **prev** [Reasoning-SQL: RL with SQL Tailored Partial Rewards](250329_Reasoning_SQL_RL_With_Partial_Rewards.md) · 250329
- **next** [Two Surfaces of Ambiguity: Complementary Ambiguity Detection for Text-to-SQL](260831_Paper_Two_Surfaces_Of_Ambiguity_Complementary_Detection_For_Text_To_SQL.md) · 260831
- **peer** [LatentRefusal: Latent-Signal Refusal for Unanswerable Text-to-SQL Queries](260115_LatentRefusal_Latent_Signal_Refusal_For_Unanswerable_Queries.md) · 260115 · [When Not to Imitate: Boundary-Aware Skill Memory for Reliable Tool-Use LLM Agents](../agent_engineering/260823_Paper_When_Not_To_Imitate_Boundary_Aware_Skill_Memory_For_Reliable_Tool_Use_LLM_Agents.md) · 260823

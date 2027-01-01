# Arctic Text2SQL: ExCoT for Execution-Guided Chain-of-Thought Optimization

**Source** Snowflake AI Research · 2025-04-02 · [original](https://www.snowflake.com/en/engineering-blog/arctic-text2sql-excot-sql-generation-accuracy/) · Bohan Zhai, Canwen Xu, Zhewei Yao, **Nicole Filippelli, Michael Wyatt, Jeff Rasley**, Yuxiong He (Snowflake AI Research) — _seven authors on the blog; the companion paper lists four_
**Difficulty** L3 · **Verdict** CORE
- **Companion paper**: **"ExCoT: Optimizing Reasoning for Text-to-SQL with Execution Feedback"** — [arXiv:2503.19988](https://arxiv.org/abs/2503.19988) (Zhai, Xu, He, Yao). The Spider figures and the ablation details below are sourced there, not from the blog.

## Summary
Introduces the ExCoT framework, which combines Chain-of-Thought (CoT) reasoning and DPO (Direct Preference Optimization) with execution feedback. The key finding is that while CoT alone or DPO alone yields little meaningful improvement on Text-to-SQL, combining the two via execution-based feedback produces a synergistic effect. Llama-3.1-Arctic-ExCoT-70B achieved a +11.14pp improvement on BIRD-dev (57.37% → 68.51%), with progressive refinement via off-policy → on-policy DPO iteration.

## Progression
Following [IBM Granite Text2SQL (240711)](240711_IBM_Granite_Text2SQL.md), which achieved BIRD 68% with a pipeline of three fine-tuned 20B models plus self-consistency, this work shifts to a training-centric approach that — instead of a few-shot pipeline — combines DPO-based preference learning with execution feedback to achieve equal or better performance (68.51%) with a single 70B model.

- **prev** [Improving Text2SQL Performance with Ease on Databricks](240513_Databricks_Improving_Text2SQL.md) · 240513
- **prev** [IBM Text-to-SQL Generator Tops Leaderboard](240711_IBM_Granite_Text2SQL.md) · 240711
- **next** [Smarter, Faster and Snowflake-Native: Real-Time Text2SQL Behind Snowflake Intelligence](251104_blog_snowflake_real_time_text_to_sql_intelligence.md) · 251104
- **next** [Arctic-Text2SQL-R1: Simple Rewards, Strong Reasoning in Text-to-SQL](250522_Arctic_Text2SQL_R1_Simple_Rewards_Strong_Reasoning.md) · 250522 — ExCoT DPO -> R1 GRPO; R1 keeps ExCoT-70B as its efficiency baseline (Arctic-7B >= ExCoT-70B)
- **next** [Learning When to Reason for Text-to-SQL via SFT and DPO](260617_Paper_Learning_When_To_Reason_For_Text_To_SQL_Via_SFT_And_DPO.md) · 260617 — ExCoT established DPO over CoT for text-to-SQL; AutoThinkSQL adds the whether-to-reason decision to the same SFT+DPO recipe
- **next** [VCoT-SQL: Enhancing Text-to-SQL Generation through Dual Chain-of-Thought Validation Training](../model_training/261031_Paper_VCoT_SQL_Enhancing_Text_to_SQL_Generation_Through_Dual_Chain_of_Thought_Validation_Training.md) · 261031 — ExCoT optimizes CoT with execution feedback on the final answer; VCoT-SQL verifies each clause-level step and trains a separate validator
- **peer** [Integrating Reasoning and Generalization in Text-to-SQL via Self-Enhanced Fine-Tuning](260614_Paper_Integrating_Reasoning_And_Generalization_In_Text_To_SQL_Via_Self_Enhanced_Fine_Tuning.md) · 260614

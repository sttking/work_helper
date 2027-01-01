# The Power of RLVR: Training a Leading SQL Reasoning Model on Databricks

**Source** Databricks · 2025-09-01 · [original](https://www.databricks.com/blog/power-rlvr-training-leading-sql-reasoning-model-databricks) · Alnur Ali, Ashutosh Baheti, Jonathan Chang, Ta-Chung Chi, Brandon Cui, Andrew Drozdov, Jonathan Frankle, Abhay Gupta, Pallavi Koppol, Sean Kulinski, Jonathan Li, Dipendra Misra, Krista Opsahl-Ong, Jose Javier Gonzalez Ortiz, **Matei Zaharia**, Yue Zhang (Databricks)
**Difficulty** L3 · **Verdict** CORE
- **Primary source for the technical content**: **[arXiv 2509.21459 — "A State-of-the-Art SQL Reasoning Model using RLVR"](https://arxiv.org/abs/2509.21459)**

## Summary
This post reveals the training methodology of the Databricks-RLVR-32B model, which applied RLVR (Reinforcement Learning with Verifiable Rewards) to achieve SOTA on the BIRD benchmark at **75.68%**. Based on Qwen 2.5 32B Coder Instruct, it uses a 2-stage pipeline that warm-starts with TAO (Test-time Adaptive Optimization) and then trains with online GRPO. It uses only the standard BIRD training set without additional synthetic/proprietary data, and achieves its final performance with 7 self-consistency responses and a parameter-free weighted majority vote.

## Progression
[Arctic-Text2SQL-R1](250522_Arctic_Text2SQL_R1_Simple_Rewards_Strong_Reasoning.md) achieved 71.83% with GRPO + execution rewards — but whereas that work relied on synthetic data and SFT initialization, this work introduces a 2-stage structure that performs an offline RL warm-start via TAO (Test-time Adaptive Optimization) and then refines with online GRPO, updating the SOTA to 75.68% using only the standard BIRD training set with no additional synthetic/proprietary data.

**Forward note.** Eight months later the same vendor's 「The next generation of Databricks Genie」 (260426, since removed from the collection) opens by declaring *"When Databricks entered this space, we chose not to build another error-prone text-to-SQL interface"* — disowning the very axis this post won. Read this document with that ending known: the BIRD figure is real and reproducible from the technical report, but the company that produced it stopped selling on it. [「Pervasive Annotation Errors Break Text-to-SQL Benchmarks and Leaderboards」](260118_Paper_Pervasive_Annotation_Errors_Break_Text_To_SQL_Benchmarks_And_Leaderboards.md), three months before that turn, supplies why the currency devalued — BIRD Mini-Dev's own annotations are **52.8%** erroneous and leaderboard rank correlation against a corrected subset falls to **rs=0.32**, so a BIRD SOTA is a weaker claim in 2026 than its 2025 announcement implied. This is a reading caution for the number, not a retraction of the method: TAO→GRPO and the execution-verifiable reward stand on their own.

- **prev** [Improving Text2SQL Performance with Ease on Databricks](240513_Databricks_Improving_Text2SQL.md) · 240513
- **prev** [IBM Text-to-SQL Generator Tops Leaderboard](240711_IBM_Granite_Text2SQL.md) · 240711
- **prev** [Arctic-Text2SQL-R1: Simple Rewards, Strong Reasoning in Text-to-SQL](250522_Arctic_Text2SQL_R1_Simple_Rewards_Strong_Reasoning.md) · 250522
- **next** [Open-Sourcing the Best Local Text-to-SQL System](251002_Contextual_AI_Open_Source_Text2SQL.md) · 251002
- **peer** [Talking to the Ground: Transforming Drilling Operations with AI-Powered Natural Language Analytics](260316_Databricks_Talking_To_The_Ground.md) · 260316
- **see also** [Achieving Human-Level Document Extraction with AI_EXTRACT Fine-Tuning](../model_training/260529_blog_snowflake_arctic_extract_fine_tuning_human_level_extraction.md) · 260529 · [Pervasive Annotation Errors Break Text-to-SQL Benchmarks and Leaderboards](260118_Paper_Pervasive_Annotation_Errors_Break_Text_To_SQL_Benchmarks_And_Leaderboards.md) · 260118

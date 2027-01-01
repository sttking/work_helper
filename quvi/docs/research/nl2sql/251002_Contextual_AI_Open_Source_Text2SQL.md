# Open-Sourcing the Best Local Text-to-SQL System

**Source** Contextual AI · 2025-10-02 · [original](https://contextual.ai/blog/open-sourcing-the-best-local-text-to-sql-system) · **Sheshansh Agrawal** (Director of Research), Thien Nguyen — Contextual AI
**Difficulty** L3 · **Verdict** CORE
- **Subtitle**: *"Lessons from BIRD and the Path to Enterprise-Scale"*

## Summary
Contextual AI open-sources the architecture by which its Contextual-SQL system achieved **#1 overall in February 2025** on the BIRD benchmark and currently **top-5** (the best among local models). With a two-stage pipeline (Generate + Select), it mass-generates 1024 candidate SQLs and then selects the optimal query via execution-based filtering + a Qwen-2.5-32B-based reward model. It empirically demonstrates the effect of inference-time scaling and shows that local models can also compete with API-based systems.

## Progression
On a different axis from how "Databricks RLVR SQL Reasoning Model" achieved 75.68% by advancing its RL training methodology, this work focuses on inference-time scaling instead of model training, reaching 75.63% via mass generation of 1024 candidates + reward-model ranking, and proves that even a local open-source model can compete with API-based systems.

- **prev** [IBM Text-to-SQL Generator Tops Leaderboard](240711_IBM_Granite_Text2SQL.md) · 240711
- **prev** [The Power of RLVR: Training a Leading SQL Reasoning Model](250901_Databricks_RLVR_SQL_Reasoning_Model.md) · 250901
- **prev** [Arctic-Text2SQL-R1: Simple Rewards, Strong Reasoning in Text-to-SQL](250522_Arctic_Text2SQL_R1_Simple_Rewards_Strong_Reasoning.md) · 250522 — BIRD leaderboard line: Arctic-R1 32B 71.83 -> Contextual-SQL 75.63 via inference-time scaling (link inherited from the merged 250529 blog entry)

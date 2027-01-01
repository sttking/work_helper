# Techniques for Improving Text-to-SQL

**Source** Google Cloud · 2025-05-16 · [original](https://cloud.google.com/blog/products/databases/techniques-for-improving-text-to-sql) · **Per Jacobsson, Principal Software Engineer** (Google Cloud)
**Difficulty** L2 · **Verdict** CORE

## Summary
- Google Cloud frames its text-to-SQL agent as three problems — schema and business concepts, user intent, and the limits of LLM generation — not as a ranked pipeline of techniques.
- The solution set is deliberately vendor-agnostic: retrieval and in-context learning, SQL-aware models, disambiguation, validation and reprompting, self-consistency, and offline evaluation.
- Read as calibration, the notable move is that Google lists a semantic layer over raw data among its own answers, despite already having mature vector-search retrieval.

## Progression
Building on the foundation where [「Improving Text2SQL Performance with Ease on Databricks」](240513_Databricks_Improving_Text2SQL.md) showed a Spider **dev** 60.9%→79.9% improvement via QLoRA-based single-model fine-tuning, Google systematizes 6 vendor-agnostic general-purpose techniques (context building, self-consistency, LLM-as-judge, etc.) to present a platform-independent NL2SQL guide.

- **prev** [Improving Text2SQL Performance with Ease on Databricks](240513_Databricks_Improving_Text2SQL.md) · 240513
- **next** [Understanding Looker's Conversational Analytics API](250825_Looker_Conversational_Analytics_API.md) · 250825
- **next** [Optimizing AlloyDB AI Text-to-SQL Accuracy](251219_Google_AlloyDB_Text2SQL_Accuracy.md) · 251219

# Improving Text2SQL Performance with Ease on Databricks

**Source** Databricks · 2024-05-13 · [original](https://www.databricks.com/blog/improving-text2sql-performance-ease-databricks) · Matthew Hayes, Evion Kim, Linqing Liu, Alnur Ali, Ritendra Datta, Sam Shah (Databricks)
**Difficulty** L2 · **Verdict** CORE

## Summary
It releases a step-by-step recipe that, using the Llama 3 8B Instruct model and prompt engineering plus QLoRA fine-tuning alone, improves the Spider benchmark score from 60.9% to 79.9% (+19pp). It proceeds in 3 stages — Zero-shot → Few-shot + sample rows → QLoRA fine-tuning — and achieves higher performance than a 70B model with just 4 hours of training on a single A100 GPU.

## Progression
Where [How We Built Text-to-SQL at Pinterest](240402_Pinterest_Text2SQL.md) solved the first bottleneck of enterprise Text-to-SQL with RAG-based table recommendation, Databricks presents a recipe for systematically raising the SQL-generation quality of the model itself. It shows that a small model can surpass a large model through the combination of prompt engineering and QLoRA fine-tuning, providing a Text-to-SQL optimization approach from a platform-vendor perspective.

- **prev** [SQLCoder 2: Technical Insights for Fine-Tuning and Dataset Generation](240201_blog_defog_sqlcoder2_technical_details.md) · 240201
- **prev** [How We Built Text-to-SQL at Pinterest](240402_Pinterest_Text2SQL.md) · 240402
- **next** [Arctic Text2SQL: ExCoT for Execution-Guided Chain-of-Thought Optimization](250402_Arctic_Text2SQL_ExCoT.md) · 250402
- **next** [The Power of RLVR: Training a Leading SQL Reasoning Model](250901_Databricks_RLVR_SQL_Reasoning_Model.md) · 250901
- **next** [Techniques for Improving Text-to-SQL](250516_Google_Techniques_Improving_Text2SQL.md) · 250516
- **next** [IBM Text-to-SQL Generator Tops Leaderboard](240711_IBM_Granite_Text2SQL.md) · 240711 — single generalist QLoRA tune vs three per-stage Granite-20B specialists
- **peer** [Talking to the Ground: Transforming Drilling Operations with AI-Powered Natural Language Analytics](260316_Databricks_Talking_To_The_Ground.md) · 260316

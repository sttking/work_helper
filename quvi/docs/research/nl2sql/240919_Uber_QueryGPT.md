# QueryGPT — Natural Language to SQL Using Generative AI

**Source** Uber · 2024-09-19 · [original](https://www.uber.com/blog/query-gpt/) · Uber Engineering
**Difficulty** L3 · **Verdict** CORE

## Summary
Uber's natural-language-to-SQL system QueryGPT targets a platform that serves **approximately 1.2 million interactive queries each month**, and reports cutting query-authoring time from "around 10 minutes" to "just about 3 minutes" (**~70% reduction**). Four agents (Intent, Table, Column Prune, QueryGPT) collaborate as a pipeline on top of business-domain-specific Workspaces, and RAG-based similarity search retrieves relevant tables and SQL samples. It began as a hackathon project ("Hackdayz") and grew, over roughly 20+ iterations, into a production service.

## Progression
Where [How We Built Text-to-SQL at Pinterest](240402_Pinterest_Text2SQL.md)'s RAG-based table recommendation and the platform vendors' multi-agent decomposition had been presented separately, Uber QueryGPT combines the two patterns and validates them in a production environment at a scale of 1.2M queries per month. It is the first to disclose real-world operational challenges at enterprise scale, such as narrowing the search scope with domain-specific Workspaces and resolving token overflow on large schemas with a Column Prune Agent.

- **prev** [A Practical Guide to Implementing Text-to-SQL LLMs in Enterprises](240130_blog_defog_practical_guide_enterprise_text_to_sql.md) · 240130
- **prev** [How We Built Text-to-SQL at Pinterest](240402_Pinterest_Text2SQL.md) · 240402
- **prev** [Building Preset AI Assist: Bringing Text-to-SQL to Superset](240806_blog_preset_ai_assist_text_to_sql_superset.md) · 240806
- **prev** [A Case Study: Text-to-SQL Failures on Enterprise Data](240313_blog_numbers_station_text_to_sql_failures_enterprise.md) · 240313 — QueryGPT Column Prune Agent / Workspace answers the long-context failure cause this case study measured
- **next** [Building DataBot: Always-On Data Assistant](260206_Building_DataBot_Always_On_Data_Assistant.md) · 260206
- **next** [Practical Text-to-SQL for Data Analytics](241209_LinkedIn_SQL_Bot.md) · 241209
- **next** [Enterprise-Grade Natural Language to SQL Generation Using LLMs](250424_blog_aws_cisco_enterprise_nl2sql_accuracy_latency_scale.md) · 250424
- **next** [Encoding Your Domain Expert: The Context Layer Behind Spotify's Data Assistant](260610_Blog_Encoding_Your_Domain_Expert_The_Context_Layer_Behind_Spotifys_Data_Assistant.md) · 260610
- **rival** [Build Your Own AI Data Analyst](250828_Blog_Build_Your_Own_AI_Data_Analyst.md) · 250828 — Bespoke four-agent NL2SQL pipeline vs. a general coding agent with no NL2SQL stack at all

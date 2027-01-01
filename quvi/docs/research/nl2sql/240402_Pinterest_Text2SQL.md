# How We Built Text-to-SQL at Pinterest

**Source** Pinterest · 2024-04-02 · [original](https://medium.com/pinterest-engineering/how-we-built-text-to-sql-at-pinterest-30bad30dabff) · Adam Obeng, J.C. Zhong, Charlie Gu (Pinterest)
**Difficulty** L2 · **Verdict** CORE

## Summary

- Pinterest built Text-to-SQL into Querybook, its open-source SQL query tool, evolving in two stages from an initial LLM-based approach to a RAG-based table recommendation engine.
- Table and query summary embeddings are stored in an OpenSearch vector DB, and relevant tables are automatically recommended via similarity search.
- The SQL acceptance rate improved from 20% to over 40%, and the higher the weight on table documentation, the more the search hit rate rose linearly (up to 90%).

## Progression
Where [“A Practical Guide to Implementing Text-to-SQL LLMs in Enterprises”](240130_blog_defog_practical_guide_enterprise_text_to_sql.md) qualitatively named metadata and golden queries — not the model — as the governing factors, [“The Key to Making Text-to-SQL Work”](240226_blog_numbers_station_key_making_text_to_sql_work.md) argued that the context-building infrastructure *around* SQL generation is the real bottleneck, and [“A Case Study: Text-to-SQL Failures on Enterprise Data”](240313_blog_numbers_station_text_to_sql_failures_enterprise.md) put the first numbers on the benchmark↔production gap (~30% accuracy drop on real customer data), this post is the line's first **production build that answers the diagnosis**: it names *table selection* as the concrete bottleneck and ships a RAG table-recommendation engine against it, reporting the acceptance rate doubling 20%→40%+ and — the quantitative payoff of the earlier context-first claim — a linear documentation-quality→search-hit-rate relationship (40%→90%). It thereby opens the *Production NL2SQL patterns* line that [Uber QueryGPT (240919)](240919_Uber_QueryGPT.md) extends by fusing this RAG table recommendation with a multi-agent split, [LinkedIn SQL Bot (241209)](241209_LinkedIn_SQL_Bot.md) carries onto a DataHub knowledge graph, and whose vector-store premise 「AWS Bedrock Agents dynamic text-to-SQL (250414)」 later inverts outright — dropping the store for live schema discovery.

- **prev** [A Practical Guide to Implementing Text-to-SQL LLMs in Enterprises](240130_blog_defog_practical_guide_enterprise_text_to_sql.md) · 240130
- **prev** [The Key to Making Text-to-SQL Work](240226_blog_numbers_station_key_making_text_to_sql_work.md) · 240226
- **prev** [A Case Study: Text-to-SQL Failures on Enterprise Data](240313_blog_numbers_station_text_to_sql_failures_enterprise.md) · 240313
- **next** [Building DataBot: Always-On Data Assistant](260206_Building_DataBot_Always_On_Data_Assistant.md) · 260206
- **next** [QueryGPT — Natural Language to SQL Using Generative AI](240919_Uber_QueryGPT.md) · 240919
- **next** [Practical Text-to-SQL for Data Analytics](241209_LinkedIn_SQL_Bot.md) · 241209
- **next** [Improving Text2SQL Performance with Ease on Databricks](240513_Databricks_Improving_Text2SQL.md) · 240513
- **next** [Building Preset AI Assist: Bringing Text-to-SQL to Superset](240806_blog_preset_ai_assist_text_to_sql_superset.md) · 240806
- **next** [Enterprise-Grade Natural Language to SQL Generation Using LLMs](250424_blog_aws_cisco_enterprise_nl2sql_accuracy_latency_scale.md) · 250424
- **next** [Inside Our In-House Data Agent](251001_Inside_Our_In_House_Data_Agent.md) · 251001

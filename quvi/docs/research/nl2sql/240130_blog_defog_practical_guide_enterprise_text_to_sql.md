# A Practical Guide to Implementing Text-to-SQL LLMs in Enterprises

**Source** Defog.ai · 2024-01-30 · [original](https://defog.ai/blog/enterprise-SQL-LLM/) · Defog.ai (YC W23)
**Difficulty** L2 · **Verdict** CORE
- **Scope note**: this is a short (3-section) practitioner essay, not a technical write-up. Its evidence base is stated as "over the past six months, Defog has collaborated with pioneering enterprises" — i.e. anecdotal vendor experience with no benchmark, no dataset, and no ablation. The accuracy figures below are Defog's own unaudited claims.

## Summary
- Defog.ai distills the core elements of productionizing a Text-to-SQL LLM from its collaboration experience with enterprise customers.
- What governs SQL-generation accuracy is not the model but the "mundane" elements of metadata and golden queries, and the leap from 90% to 99%+ hinges on iterative feedback and incremental training.
- For pilot design it proposes starting with minimal integration but choosing a dataset challenging enough to prove value before scaling.

## Progression
This post is an early practical guide that organized the realistic challenges from an enterprise-production perspective, written at the height of NL2SQL's academic accuracy competition — the era in which [「DIN-SQL: Decomposed In-Context Learning」(230421)](230421_DIN_SQL_Decomposed_In_Context_Learning_Text_to_SQL.md) established ICL module decomposition and [「DAIL-SQL: Text-to-SQL Empowered by LLMs」(230829)](230829_DAIL_SQL_Text_to_SQL_Empowered_By_LLMs_Benchmark.md) systematized the prompt design space, both measured on Spider. Whereas those contemporaneous papers optimized Spider/BIRD benchmark accuracy, this post was the first in the collection to systematize the production-specific problems that benchmark accuracy does not capture: metadata quality, golden-query accumulation, and pilot design. It thereby opens the *authoring-cost* axis that [「The Key to Making Text-to-SQL Work」(240226)](240226_blog_numbers_station_key_making_text_to_sql_work.md) states as a thesis one month later.

- **prev** [DIN-SQL: Decomposed In-Context Learning of Text-to-SQL with Self-Correction](230421_DIN_SQL_Decomposed_In_Context_Learning_Text_to_SQL.md) · 230421 — Defog production guide positions itself against the Spider-accuracy era DIN-SQL established
- **prev** [Text-to-SQL Empowered by Large Language Models: A Benchmark Evaluation (DAIL-SQL)](230829_DAIL_SQL_Text_to_SQL_Empowered_By_LLMs_Benchmark.md) · 230829 — same: DAIL-SQL prompt design space as the benchmark-optimizing contemporary the post contrasts with
- **next** [SQLCoder 2: Technical Insights for Fine-Tuning and Dataset Generation](240201_blog_defog_sqlcoder2_technical_details.md) · 240201
- **next** [How We Built Text-to-SQL at Pinterest](240402_Pinterest_Text2SQL.md) · 240402
- **next** [QueryGPT — Natural Language to SQL Using Generative AI](240919_Uber_QueryGPT.md) · 240919
- **next** [Practical Text-to-SQL for Data Analytics](241209_LinkedIn_SQL_Bot.md) · 241209
- **next** [Inside Our In-House Data Agent](251001_Inside_Our_In_House_Data_Agent.md) · 251001
- **next** [Small Bets, Big Impact: Building GenBI at a Fortune 100](251223_northwestern_mutual_genbi_small_bets.md) · 251223
- **next** [The Key to Making Text-to-SQL Work](240226_blog_numbers_station_key_making_text_to_sql_work.md) · 240226 — Defog opens the authoring-cost axis one month before Numbers Station states it as thesis (NL-AutoContext precursor)
- **next** [A Case Study: Text-to-SQL Failures on Enterprise Data](240313_blog_numbers_station_text_to_sql_failures_enterprise.md) · 240313
- **next** [Building Preset AI Assist: Bringing Text-to-SQL to Superset](240806_blog_preset_ai_assist_text_to_sql_superset.md) · 240806
- **next** [Open Source MetricFlow: Governed Metrics to Power Trustworthy AI and Agents](251218_blog_dbt_open_source_metricflow_governed_metrics.md) · 251218
- **next** [Arctic-Text2SQL-R2: What It Takes to Beat Frontier Models on Enterprise SQL](260527_Blog_Arctic_Text2SQL_R2_Beat_Frontier_Models_Enterprise_SQL.md) · 260527

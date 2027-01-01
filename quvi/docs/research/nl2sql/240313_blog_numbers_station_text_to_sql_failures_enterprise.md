# A Case Study: Text-to-SQL Failures on Enterprise Data

**Source** Numbers Station · 2024-03-13 · [original](https://numbersstation.ai/a-case-study-text-to-sql-failures-on-enterprise-data/) · Manasi Ganti (intern, University of Washington) — Numbers Station
**Difficulty** L3 · **Verdict** CORE
- **Source access**: the live site fails its TLS handshake; readable via the Wayback capture.

## Summary
A case study in which Numbers Station analyzed real enterprise customer SQL logs, then **built a purpose-made 200-query benchmark reproducing what it found**, and evaluated GPT-4, GPT-3.5, BigCode Starcoder, NSQL Llama-2, and NSQL 6B on it. The headline result is that every model lands in the **0.06–0.365 execution-accuracy band** on enterprise-shaped data — GPT-4 manages only **0.345** — against the same models' strong Spider numbers. It attributes the collapse to three failure causes (long context length, unclear question formulation, greater query complexity) and isolates each with a controlled sweep. The closing argument is that the research community needs enterprise-shaped benchmarks, not that a particular product solves it.

## Progression
Building on the foundation where [“A Practical Guide to Implementing Text-to-SQL LLMs in Enterprises”](240130_blog_defog_practical_guide_enterprise_text_to_sql.md) qualitatively laid out the key success factors of enterprise NL2SQL, and [“The Key to Making Text-to-SQL Work”](240226_blog_numbers_station_key_making_text_to_sql_work.md) argued that the infrastructure "around" SQL generation is the real bottleneck, this post puts the first numbers on the benchmark vs. production gap — a purpose-built 200-query enterprise-shaped benchmark on which no model clears 0.365 execution accuracy, with the loss decomposed across schema length (−28.5pp), question phrasing (−12.3% on realistic wording), and join complexity.

- **prev** [The Key to Making Text-to-SQL Work](240226_blog_numbers_station_key_making_text_to_sql_work.md) · 240226
- **prev** [A Practical Guide to Implementing Text-to-SQL LLMs in Enterprises](240130_blog_defog_practical_guide_enterprise_text_to_sql.md) · 240130
- **next** [Spider 2.0: Evaluating Language Models on Real-World Enterprise Text-to-SQL Workflows](241112_Spider_2_Evaluating_Real_World_Enterprise_Text_to_SQL.md) · 241112
- **next** [How We Built Text-to-SQL at Pinterest](240402_Pinterest_Text2SQL.md) · 240402
- **next** [Snowflake Cortex Analyst: Evaluating Text-to-SQL Accuracy for Real-World BI](241201_Cortex_Analyst_Text2SQL_Accuracy_BI.md) · 241201
- **next** [Is Long Context All You Need? Leveraging LLM's Extended Context for NL2SQL](250121_Is_Long_Context_All_You_Need_NL2SQL.md) · 250121
- **next** [Building Preset AI Assist: Bringing Text-to-SQL to Superset](240806_blog_preset_ai_assist_text_to_sql_superset.md) · 240806
- **next** [QueryGPT — Natural Language to SQL Using Generative AI](240919_Uber_QueryGPT.md) · 240919 — QueryGPT Column Prune Agent / Workspace answers the long-context failure cause this case study measured
- **next** [Enterprise-Grade Natural Language to SQL Generation Using LLMs](250424_blog_aws_cisco_enterprise_nl2sql_accuracy_latency_scale.md) · 250424 — AWS-Cisco identity-lookup + decomposition stage answers the unclear-question-formulation failure cause

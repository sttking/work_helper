# Building Preset AI Assist: Bringing Text-to-SQL to Superset

**Source** Preset · 2024-08-06 · [original](https://preset.io/blog/building-preset-ai-assist-how-we-brought-text-to-sql-into-apache-superset/) · **Diego Pucci** (Preset) — filed under Data Engineering, 10 min read, **1,834 words**
**Difficulty** L3 · **Verdict** CORE
> 🔴 **An entire Key Insights section was fabricated.** "The Importance of Trust, Context, and Real Data" — including the quoted line *"Knowing when not to answer is a feature, not a flaw"* — has no basis in the post. Occurrence counts across the full text: `not to answer` **0**, `trust` **0**, `flaw` **0**, `uncertain` **0**, `clarif` **0**, `I don't know` **0**, `messiness` **0**, `hallucin` **0**. The post never discusses refusal, uncertainty, or model trust.
>
> 🔴 **The "~30% benchmark-vs-production gap" claim is also unsupported** — `production` **0** occurrences. The post uses Spider *positively*, as its accuracy-verification tool, and never contrasts it against production difficulty.
>
> ✅ Everything else checks out: the 50% → 75% figures, the three dialects, pgvector's rationale, the OpenAI embedding service, cosine similarity, the NLP sample-data similarity search, the three-prompt sequence, and the Spider testing.

## Summary
- Preset, the commercial host of Apache Superset, brought Text-to-SQL into SQL Lab as AI Assist, built on a pgvector RAG over table, column, and metadata embeddings.
- Cosine similarity against OpenAI embeddings selects the relevant tables, and the LLM is then called in sequence — dialect transpilation, fixer, suggestion — rather than once.
- Accuracy moved from roughly 50% to a 75%+ target across Postgres, BigQuery, and Snowflake, held to account by an in-house Spider-based evaluation framework.

## Progression
In the context where [「A Practical Guide to Implementing Text-to-SQL LLMs in Enterprises」](240130_blog_defog_practical_guide_enterprise_text_to_sql.md) laid out metadata-centric enterprise principles, and [「A Case Study: Text-to-SQL Failures on Enterprise Data」](240313_blog_numbers_station_text_to_sql_failures_enterprise.md) quantitatively analyzed the benchmark vs production gap, this post presents a concrete case of integrating end-to-end Text-to-SQL into an open-source BI platform (Apache Superset). Whereas [「How We Built Text-to-SQL at Pinterest」](240402_Pinterest_Text2SQL.md) was a case of adding RAG-based table recommendation to an internal query tool, Preset addresses the challenges specific to a BI tool — multi-dialect support and a pgvector-based RAG implementation.

- **prev** [A Practical Guide to Implementing Text-to-SQL LLMs in Enterprises](240130_blog_defog_practical_guide_enterprise_text_to_sql.md) · 240130
- **prev** [A Case Study: Text-to-SQL Failures on Enterprise Data](240313_blog_numbers_station_text_to_sql_failures_enterprise.md) · 240313
- **prev** [How We Built Text-to-SQL at Pinterest](240402_Pinterest_Text2SQL.md) · 240402
- **next** [QueryGPT — Natural Language to SQL Using Generative AI](240919_Uber_QueryGPT.md) · 240919
- **next** [Practical Text-to-SQL for Data Analytics](241209_LinkedIn_SQL_Bot.md) · 241209

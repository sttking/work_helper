# Snowflake Cortex Analyst: Evaluating Text-to-SQL Accuracy for Real-World Business Intelligence Scenarios

**Source** Snowflake · 2024-12-01 · [original](https://www.snowflake.com/en/engineering-blog/cortex-analyst-text-to-sql-accuracy-bi/) · **Renee Huang** / Snowflake
**Difficulty** L3 · **Verdict** CORE
⚠️ **Four of this document's sections were not sourced from this post.** The academic-benchmark figures, the Theodo independent evaluation, the "Databricks Genie ~79%" row and the four-metric evaluation framework are all absent from the page — and the last of them **inverts** the post's actual position. The four claims the post *does* make (90%+, ~2× GPT-4o, ~14% vs other solutions, GPT-4o at 51%) are exact.

## Summary
It analyzes why academic benchmarks (Spider, BIRD) fail to adequately reflect real enterprise BI environments, and presents Cortex Analyst's methodology for evaluating real-world accuracy. It covers the core challenges that arise in actual BI — encrypted column names, large-scale schemas, literal-value matching, complex JOINs, and business-logic consistency — and explains how Cortex Analyst achieves 90%+ accuracy, roughly 2× GPT-4o alone and 14% higher than competing solutions. An independent evaluation (Theodo) shows 56% execution accuracy, diverging from the internal benchmark and underscoring the importance of evaluation conditions.

## Progression
Where [「Spider 2.0」](241112_Spider_2_Evaluating_Real_World_Enterprise_Text_to_SQL.md) supplied the benchmark-side evidence that enterprise-scale DBs (1,000+ columns, cloud workflow tasks) collapse frontier accuracy, this post turns from *how Cortex Analyst is built* — a hand-authored YAML semantic model driving a multi-LLM pipeline — to *how its accuracy is measured*, taking that collapse as its premise and asking what a BI-realistic evaluation set must contain. As the competing product to Databricks Genie’s agent-ensemble architecture, Snowflake Cortex Analyst focuses on the question "how do you measure and achieve accuracy in real BI environments?" It demonstrates the gap between academic benchmarks and real-world accuracy with concrete numbers, and is the first to systematically classify enterprise-specific challenges such as literal matching, encrypted column names, and complex JOINs.

- **prev** [A Case Study: Text-to-SQL Failures on Enterprise Data](240313_blog_numbers_station_text_to_sql_failures_enterprise.md) · 240313
- **prev** [Spider 2.0: Evaluating Language Models on Real-World Enterprise Text-to-SQL Workflows](241112_Spider_2_Evaluating_Real_World_Enterprise_Text_to_SQL.md) · 241112 — Cortex Analyst cites the Spider 2.0 enterprise-collapse result as premise for BI-realistic evaluation
- **next** [Snowflake Cortex Analyst: Preventing Join Hallucinations and Double Counting](260201_Cortex_Analyst_Preventing_Join_Hallucinations.md) · 260201

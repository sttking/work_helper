# Enterprise-Grade Natural Language to SQL Generation Using LLMs: Balancing Accuracy, Latency, and Scale

**Source** AWS + Cisco · 2025-04-24 · [original](https://aws.amazon.com/blogs/machine-learning/enterprise-grade-natural-language-to-sql-generation-using-llms-balancing-accuracy-latency-and-scale/) · AWS (Daniel Vaquero) + Cisco (Renuka Kumar, Thomas Matthew)
**Difficulty** L3 · **Verdict** CORE
🔴 **Read the metric before citing the number.** The post's "over 95%" is **string matching of the generated query against a target SQL query**, over **100 queries**, on the authors' own test set — not execution accuracy and not comparable to a benchmark score. And "1–3 seconds" is **SQL generation time alone**, from a sentence that also names a *slower* measured regime.

## Summary
AWS and Cisco jointly developed an enterprise NL2SQL pattern, which they now make public. To address the complexity of enterprise DBs — nested tables, multi-dimensional data structures (e.g., cells that contain arrays), and hundreds to thousands of domain-specific tables distributed across multiple environments such as Amazon Aurora, Oracle, and Teradata — they decompose the NL2SQL process into focused steps and narrow each stage's generative focus to a specific data domain. With Claude Haiku 3 (and Code Llama 13B) on Amazon Bedrock, they report **over 95% string-match accuracy and over 95% run-to-run consistency on 100 queries** across three data domains, with **SQL generation in 1–3 seconds**, on an AWS Lambda-based serverless architecture. The post is framed as extending an earlier AWS piece, *"Generating value from enterprise data: Best practices for Text2SQL and generative AI"*, whose guidelines it says "might be sufficient for your needs, depending on the inherent complexity of the database schemas."

## Progression
While [QueryGPT (240919)](240919_Uber_QueryGPT.md) and [LinkedIn SQL Bot (241209)](241209_LinkedIn_SQL_Bot.md) demonstrated the production operation of a multi-agent pipeline, AWS-Cisco focuses on preprocessing decomposition that reduces the burden on the LLM. The key differentiator is that, instead of handling a complex query in one shot, it decomposes the task into the sequential stages of domain classification → named entity extraction → identity lookup → SQL generation, achieving **over 95% string-match accuracy on a 100-query in-house test set** with **SQL generation in 1–3 seconds** on a lightweight model like Claude Haiku 3. Whereas Uber shortened query-generation time through 4-agent collaboration, AWS-Cisco presents a path that lowers the model cost itself by refining the preprocessing stages.

- **prev** [How We Built Text-to-SQL at Pinterest](240402_Pinterest_Text2SQL.md) · 240402
- **prev** [QueryGPT — Natural Language to SQL Using Generative AI](240919_Uber_QueryGPT.md) · 240919
- **prev** [Practical Text-to-SQL for Data Analytics](241209_LinkedIn_SQL_Bot.md) · 241209
- **prev** [A Case Study: Text-to-SQL Failures on Enterprise Data](240313_blog_numbers_station_text_to_sql_failures_enterprise.md) · 240313 — AWS-Cisco identity-lookup + decomposition stage answers the unclear-question-formulation failure cause
- **next** [Small Bets, Big Impact: Building GenBI at a Fortune 100](251223_northwestern_mutual_genbi_small_bets.md) · 251223

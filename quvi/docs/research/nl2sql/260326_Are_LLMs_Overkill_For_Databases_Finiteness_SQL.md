# Are LLMs Overkill for Databases?: A Study on the Finiteness of SQL

**Source** arXiv · 2026-03-26 · [original](https://arxiv.org/abs/2603.25568) · Yue Li, David Mimno, Unso Eun Seo Jo (**Cornell University**)
**Difficulty** L3 · **Verdict** CORE

## Abstract

Although code-generation LLMs have made data access via natural-language-to-SQL translation easy, this paper fundamentally questions how hard generating SQL code actually is. While databases themselves can grow in complexity without bound, the complexity of the SQL queries derived from real user questions is finitely bounded by practicality and human needs. Analyzing a sample of 376 databases, the paper shows that SQL queries — which are translations of natural-language questions — have finite practical complexity, and that there is no clear monotonic relationship between the number of database tables and query complexity. In templated form, SQL queries follow a Power Law-like frequency distribution, and just 13% of all template types can cover 70% of test queries. This suggests that, in the database-access domain, LLMs operate within a narrow and highly stereotyped space, and that a template-based approach may be safer, cheaper, and more auditable.

## Progression
- **prev** [Agent Bain vs. Agent McKinsey: A New Text-to-SQL Benchmark for the Business Domain](251008_CORGI_Text_to_SQL_Benchmark_Business_Domain.md) · 251008
- **next** [Reliable Answers for Recurring Questions: Boosting Text-to-SQL Accuracy with Template Constrained Decoding](260430_TeCoD_Template_Constrained_Decoding_for_Recurring_Text_to_SQL.md) · 260430

# Small Bets, Big Impact: Building GenBI at a Fortune 100

**Source** AI Engineer · 2025-12-23 · [original](https://www.youtube.com/watch?v=LU9KgcZDRfY) · **Asaf Bord** (Northwestern Mutual) — conference talk on the **AI Engineer** channel
**Difficulty** L2 · **Verdict** CORE

## Summary
- The claim is budgetary, not technical: at a risk-averse Fortune 100 you fund GenBI as an incremental roadmap of small bets, each six-week sprint shipping an artifact executives can stop after.
- Four agents in sequence — metadata, RAG over certified reports, SQL generation, BI answer — and the RAG stage alone automates most of the report-finding work, about 2 of 10 BI FTEs.
- Governance is the build-versus-buy argument: third-party GenBI tools, Databricks Genie named among them, are much harder to govern from the outside than from the inside.

## Progression
**Cross-link to NL(blog)-2 · production NL2SQL.** As an enterprise-deployment case of NL(blog)-2 (the semantic-layer approach), it shares technical context with "LinkedIn SQL Bot" (241209)'s 6-agent LangGraph deployment, but focuses on a large enterprise's budget/governance/risk-management strategy (the "small bets" methodology) rather than technical architecture.

- **prev** [A Practical Guide to Implementing Text-to-SQL LLMs in Enterprises](240130_blog_defog_practical_guide_enterprise_text_to_sql.md) · 240130
- **prev** [Enterprise-Grade Natural Language to SQL Generation Using LLMs](250424_blog_aws_cisco_enterprise_nl2sql_accuracy_latency_scale.md) · 250424
- **prev** [Practical Text-to-SQL for Data Analytics](241209_LinkedIn_SQL_Bot.md) · 241209
- **prev** [Optimizing AlloyDB AI Text-to-SQL Accuracy](251219_Google_AlloyDB_Text2SQL_Accuracy.md) · 251219

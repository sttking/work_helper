# Practical Text-to-SQL for Data Analytics

**Source** LinkedIn · 2024-12-09 · [original](https://www.linkedin.com/blog/engineering/ai/practical-text-to-sql-for-data-analytics) · Albert Chen (LinkedIn) — **16+ co-authors** listed (Manas Bundele, Gaurav Ahlawat, Patrick Stetz, Qiang Fei, Bharadwaj Jayaraman, and others); *"built… over 1 year across a **virtual team** that has domain expertise in our priority product areas"*
**Difficulty** L3 · **Verdict** CORE
> ✅ **Every figure and named component verifies**, including the two headline metrics verbatim: *"~95% rated SQL Bot's query accuracy 'Passes' or above, and ~40% rated the query accuracy 'Very Good' or 'Excellent'"*, and the EBR **top 20 → LLM re-ranker top 7** pipeline. Gaps only.
>
> ⚠️ One precision note: **"Fix with AI" accounts for 80% of *sessions*** — *"easy to develop but has very high usage—accounting for 80% of our sessions"* — which is a stronger and more specific claim than "80% usage rate". (`K_ret = 20` is the document's own notation; the post writes "top 20 tables".)

## Summary
It unveils the 6-agent pipeline architecture of SQL Bot, integrated into LinkedIn's DARWIN platform. Built on LangChain/LangGraph, sequential agents — Table Retrieval → Table Ranking → Field Selection → Query Writing → Validator → Self-Correction — collaborate, and a DataHub-based knowledge graph manages table/column metadata and usage patterns. It achieves **95%** user accuracy satisfaction and an **80% usage rate** for the "Fix with AI" feature.

## Progression
Where [How We Built Text-to-SQL at Pinterest](240402_Pinterest_Text2SQL.md) and [QueryGPT](240919_Uber_QueryGPT.md) showed, respectively, RAG-based table recommendation and the production operation of a multi-agent pipeline, LinkedIn SQL Bot refines this into a 6-agent sequential pipeline and combines it with Knowledge-Graph-based metadata management. In particular, the Validator + Self-Correction loop and the "Fix with AI" feature (80% usage rate) establish the practical enterprise-NL2SQL pattern of post-generation validation-and-correction.

- **prev** [A Practical Guide to Implementing Text-to-SQL LLMs in Enterprises](240130_blog_defog_practical_guide_enterprise_text_to_sql.md) · 240130
- **prev** [How We Built Text-to-SQL at Pinterest](240402_Pinterest_Text2SQL.md) · 240402
- **prev** [Building Preset AI Assist: Bringing Text-to-SQL to Superset](240806_blog_preset_ai_assist_text_to_sql_superset.md) · 240806
- **prev** [QueryGPT — Natural Language to SQL Using Generative AI](240919_Uber_QueryGPT.md) · 240919
- **next** [Bloomberg PEXA Framework](251201_Bloomberg_PEXA_Framework.md) · 251201
- **next** [Enterprise-Grade Natural Language to SQL Generation Using LLMs](250424_blog_aws_cisco_enterprise_nl2sql_accuracy_latency_scale.md) · 250424
- **next** [Small Bets, Big Impact: Building GenBI at a Fortune 100](251223_northwestern_mutual_genbi_small_bets.md) · 251223

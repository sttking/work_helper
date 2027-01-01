# Optimizing AlloyDB AI Text-to-SQL Accuracy

**Source** Google Cloud · 2025-12-19 · [original](https://cloud.google.com/blog/products/databases/optimizing-alloydb-ai-text-to-sql-accuracy) · **Yannis Papakonstantinou** (Distinguished Engineer) and **Reza Sherkat** (Staff Software Engineer, Databases) — Google Cloud _(named 2026-08-01)_ _(the page's H1 is "**Achieve near-100% accurate text-to-SQL for your agentic apps**"; the archive title comes from the URL slug)_
**Difficulty** L2 · **Verdict** CORE
- **Status**: ⚠️ the AlloyDB AI natural language API is *"**currently in preview**"* _(added 2026-08-01)_

## Summary
It introduces a methodology by which AlloyDB AI's natural-language API **iteratively improves accuracy to ~100%** (hill-climbing) through three pillars (Descriptive Context, Prescriptive Context, Value Index). Starting from automatically generated descriptive context, it controls the accurate interpretation of difficult questions with SQL templates and facets, and resolves DB-specific terms (SKU, employee names, etc.) with the value index. It supports integration with agentic applications, allowing the DB to be used as a tool for autonomous agents.

## Progression
Whereas [「Techniques for Improving Text-to-SQL」](250516_Google_Techniques_Improving_Text2SQL.md) covered the overall landscape of accuracy-improvement techniques and [「Looker Conversational Analytics API」](250825_Looker_Conversational_Analytics_API.md) covered semantic-layer-based product integration, this article presents a concrete hill-climbing workflow that iteratively improves accuracy to ~100% via three pillars: Descriptive/Prescriptive Context and Value Index.

- **prev** [Techniques for Improving Text-to-SQL](250516_Google_Techniques_Improving_Text2SQL.md) · 250516
- **prev** [Understanding Looker's Conversational Analytics API](250825_Looker_Conversational_Analytics_API.md) · 250825
- **next** [Building DataBot: Always-On Data Assistant](260206_Building_DataBot_Always_On_Data_Assistant.md) · 260206
- **next** [Snowflake Cortex Analyst: Preventing Join Hallucinations and Double Counting](260201_Cortex_Analyst_Preventing_Join_Hallucinations.md) · 260201
- **next** [Small Bets, Big Impact: Building GenBI at a Fortune 100](251223_northwestern_mutual_genbi_small_bets.md) · 251223

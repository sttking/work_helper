# Chat with your data from anywhere: Announcing Google's Conversational Analytics API

**Source** Google Cloud · 2025-08-25 · [original](https://cloud.google.com/blog/products/data-analytics/understanding-lookers-conversational-analytics-api) · **Richard Kuzma, Group Product Manager, Data Agents** — Google Cloud
**Difficulty** L2 · **Verdict** CORE
⚠️ **The URL slug and the article disagree.** The page's HTML `<title>` is still *"Understanding Looker's Conversational Analytics API"* — which is where the previous H1 came from — but the **article body is headed "Chat with your data from anywhere: Announcing Google's Conversational Analytics API"**, bylined **August 26, 2025**. The slug preserves an earlier title. The URL is retained above because it is the live address; the H1 now matches what the post actually says. (This is the second document in this sweep whose title came from a slug rather than the page — cf. 「Wren AI dbt integration (260106)」.)
⚠️ **`LookML` occurs 0 times in the post.** It says "Looker's **semantic layer**", "Looker's trusted semantic model", "the **analyst-curated** semantic layer". LookML is of course what backs it, but the term is this archive's substitution and has been removed from quoted framing.

## Summary
The Conversational Analytics API was introduced at Google Cloud Next '25; **this post announces its release in public preview**. It "lets developers embed natural-language query functionality in custom applications, internal tools, or workflows", already powers Looker and BigQuery data canvas, and composes **six** agent tools. Quoting the semantic-layer claim exactly: "When pairing Conversational Analytics API with Looker, **Looker's semantic layer reduces data errors in gen AI natural language queries by as much as two thirds**, so that queries are sourced in truth." Agents can be wrapped "with **ADK and MCP**" to build multi-agent architectures, i.e. used as a tool of an orchestrator agent.

## Progression
Where [「Techniques for Improving Text-to-SQL」](250516_Google_Techniques_Improving_Text2SQL.md) covered the key techniques of the Text-to-SQL pipeline, this article shows an approach to productizing NL2SQL as a platform-native feature through LookML semantic-layer integration and ADK-based multi-agent tool composition.

- **prev** [Introducing Spotter: Your AI Analyst](241113_blog_thoughtspot_spotter_ai_analyst.md) · 241113
- **prev** [Techniques for Improving Text-to-SQL](250516_Google_Techniques_Improving_Text2SQL.md) · 250516
- **next** [Optimizing AlloyDB AI Text-to-SQL Accuracy](251219_Google_AlloyDB_Text2SQL_Accuracy.md) · 251219
- **next** [Open Source MetricFlow: Governed Metrics to Power Trustworthy AI and Agents](251218_blog_dbt_open_source_metricflow_governed_metrics.md) · 251218

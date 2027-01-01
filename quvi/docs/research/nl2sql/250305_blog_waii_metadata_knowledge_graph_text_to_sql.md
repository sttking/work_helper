# Unlocking the Power of Text-to-SQL: How Metadata Makes the Difference

**Source** Waii · 2025-03-05 · [original](https://blog.waii.ai/unlocking-the-power-of-text-to-sql-how-metadata-makes-the-difference-2f42aaba4e84) · Gunther Hagleitner (Waii)
**Difficulty** L2 · **Verdict** CORE
Post sections: *The Secret Ingredient: Metadata Magic · Automatic Semantic Context Generation · Leveraging Your Existing Documentation · 360° Evaluation · Continuous Learning · Organization That Makes Sense · Version Control Ready · From Zero to Insights in Record Time · The Result · See It In Action.*

## Summary
- Waii's CEO argues metadata, not the model, is what separates good text-to-SQL from great — claiming a strategy that "can quickly achieve 95%+ accuracy", with no benchmark given.
- The substrate is a metadata knowledge graph: auto-generated from the database, enriched by ingesting existing documentation and semantic layers, refined by administratively gated user feedback.
- Its most concrete contributions are YAML metadata-as-code versioned in GitHub, and Archerfish, a Microsoft-partnered evaluation measuring user intent rather than syntactic accuracy.

## Progression
Before Salesforce announced its acquisition of Waii (2025-08-07, closed 2025-08-15), this post details Waii's core technical differentiator — metadata knowledge graph based text-to-SQL. In the context where Snowflake introduced semantic-model based text-to-SQL with Cortex Analyst, Waii demonstrates an approach that goes beyond the semantic model, extending to a knowledge graph automatically built from DB metadata.

On the semantic-layer *authoring-cost* line (NL-AutoContext), this post is the third step rather than the first: [The Key to Making Text-to-SQL Work (240226)](240226_blog_numbers_station_key_making_text_to_sql_work.md) established the founding claim that the bottleneck is not the model but the cost of building metadata/context, Cortex Analyst answered it with a hand-authored YAML semantic model, and Waii answers it with a *richer* substrate — table/column relations, business metrics, and learned interaction history in one graph. The substrate grows but ownership stays human, which is precisely the constraint the next entry on the line, [Mining Query History / Semantic View Autopilot (260423)](260423_blog_snowflake_mining_query_history_semantic_models_ai.md), attacks by mining the layer out of query history instead of having it authored.

- **prev** [The Key to Making Text-to-SQL Work](240226_blog_numbers_station_key_making_text_to_sql_work.md) · 240226 — NL-AutoContext origin: Waii's metadata KG is a richer substrate answering the "bottleneck is context-building cost" claim (Progression subsection)
- **next** [Encoding Your Domain Expert: The Context Layer Behind Spotify's Data Assistant](260610_Blog_Encoding_Your_Domain_Expert_The_Context_Layer_Behind_Spotifys_Data_Assistant.md) · 260610 — The lineage holding that metadata/context is the key to NL2SQL accuracy
- **next** [Snowflake Horizon Context: The Governed Context Layer for AI, BI and Apps](260602_Blog_Snowflake_Horizon_Context_Governed_Context_Layer.md) · 260602
- **see also** [STRATOS: Bridging the Symbolic-to-Numeric Gap in Spatio-Temporal Text-to-SQL for Meteorological Data](260703_Paper_STRATOS_Bridging_Symbolic_To_Numeric_Gap_Spatio_Temporal_Text_To_SQL_Meteorological_Data.md) · 260703

# How a Semantic View Should Be Built

**Source** Snowflake · 2026-05-06 · [original](https://www.snowflake.com/en/blog/engineering/how-to-build-semantic-view/) · Abhinav Vadrevu (Snowflake)
**Difficulty** L2 · **Verdict** CORE
  > **How it was fetched** (the earlier failure was real): `snowflake.com` is client-rendered on Adobe AEM and returns ~50 characters of text to a plain `curl`; `.plain.html` 404s and the `hlx.live` origin is 403. A **reader-proxy fetch** (`r.jina.ai/<url>`) returns the full article, and **JSON-LD in the shell HTML** carries authors and dates. Method discovered while verifying [the Cortex-agents post (260525)](260525_blog_snowflake_ontology_grounded_cortex_agents.md).
  > 🔴 **Second flagged item also resolved: the "goes stale within 6 months" claim is a hypothetical, not a measurement.** The article says "A semantic view that was accurate **six months ago** can quietly drift out of alignment if nobody is maintaining it" — an illustration, not a finding. It should not be cited as a quantitative claim, and the caution to that effect was well placed.
  > 🔴 **And the third: the "why most semantic views fail" framing the metadata hinted at does exist in the body**, as a three-failure-mode statement that was missing from this document.

## Summary
- Semantic views fail for input reasons, not model reasons: definitions that don't match how the business operates, coverage that misses what people ask, and silent drift as data evolves.
- So building one is evidence synthesis, not manual authoring — mine the artifacts the organization already produced (Tableau, dbt, SQL) and judge them by consensus rather than frequency.
- Confidence becomes explicit rather than hidden, which turns the expert's job from authoring definitions into curating proposals that arrive with their supporting evidence attached.

## Progression
This post sits on the **design principles for automating semantic-layer construction** progression line of the ontology/semantic-layer collection. Where [「Mining Query History to Build Better Semantic Models for AI」](../nl2sql/260423_blog_snowflake_mining_query_history_semantic_models_ai.md) revealed the **operational mechanic** of compressing 90 days of query history through a 4-stage pipeline (inverted index → signal extraction → candidate validation → SQL-to-business translation), this piece lays out the **6 design-philosophy principles** that underlie that system — consensus over frequency, confidence tiering over monolithic definitions, continuous evolution over manual maintenance. Where [「The Semantic Web」](010501_blog_the_semantic_web_berners_lee.md) is the origin that cast the vision of machine-readable data, and [「Building with AIP: Semantic Search」](231129_Building_With_AIP_Semantic_Search.md) showed a production implementation of semantic search over an ontology, this piece makes explicit the missing piece in between — the evidence-synthesis paradigm of **mining organizational artifacts to synthesize a semantic layer**.

- **prev** [The Semantic Web](010501_blog_the_semantic_web_berners_lee.md) · 010501
- **prev** [The Missing Context Layer for AI Agents Over Business Data](../nl2sql/260402_blog_wren_ai_missing_context_layer_ai_agents_business_data.md) · 260402
- **prev** [Inside Our In-House Data Agent](../nl2sql/251001_Inside_Our_In_House_Data_Agent.md) · 251001
- **prev** [Mining Query History to Build Better Semantic Models for AI](../nl2sql/260423_blog_snowflake_mining_query_history_semantic_models_ai.md) · 260423
- **prev** [Building with AIP: Semantic Search](231129_Building_With_AIP_Semantic_Search.md) · 231129
- **next** [Introducing Cortex Sense: Grounded Context for the Data You Never Modeled](../nl2sql/260630_Blog_Introducing_Cortex_Sense_Grounded_Context_Data_You_Never_Modeled.md) · 260630 — same-author Autopilot authoring; Cortex Sense keeps governed semantic views as top-authority signal
- **next** [Building an Internal Context Layer for AI Agents at Snowflake](../context_memory/260817_Blog_Building_An_Internal_Context_Layer_For_AI_Agents_At_Snowflake.md) · 260817 — semantic-view authoring guidance instantiated internally with materializations and dbt CI
- **next** [OntoDoc: Automatically Generating Ontology Resource Descriptions](261031_Paper_OntoDoc_Automatically_Generating_Ontology_Resource_Descriptions.md) · 261031 — Building the layer is evidence synthesis, not hand-authoring; OntoDoc applies that to ontology term descriptions, writing an evidence-grounded assumption list before the text
- **peer** [Accelerating Semantic Views with Materializations](260812_Blog_Accelerating_Semantic_Views_With_Materializations.md) · 260812

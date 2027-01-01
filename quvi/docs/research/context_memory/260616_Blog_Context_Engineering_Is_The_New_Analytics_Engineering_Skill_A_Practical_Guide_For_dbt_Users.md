# Context engineering is the new analytics engineering skill: a practical guide for dbt users

**Source** dbt Labs · 2026-06-16 · [original](https://www.getdbt.com/blog/context-engineering-is-the-new-analytics-engineering-skill-a-practical-guide-for-dbt-users) · Daniel Poppy (**dbt Labs**)
**Difficulty** L2 · **Verdict** KEEP

## Summary
- Context engineering decides what an AI system gets, in what format, and at what specificity — above prompt engineering, broader than RAG.
- The thesis: analytics engineers already do this work under another name — MetricFlow definitions, model descriptions and schema contracts are all encodings of business context.
- Four dbt mechanisms carry it (descriptions, MetricFlow, contracts, column-level lineage), with three starter patterns scoped in hours.

## Progression
This sits on the dbt Labs semantic-layer-becomes-context-layer strand of the cross-vendor "produced, governed context artifact" thesis. [「From Analytics Engineer to Context Engineer」](260806_Blog_From_Analytics_Engineer_To_Context_Engineer.md) is the same organization making the same reframe two months later — and stronger, carrying its own token-economics data — so this piece is the earlier, thinner statement despite preceding it chronologically. [「Semantic Layer vs. Text-to-SQL: 2026 Benchmark Update」](../nl2sql/260407_Blog_Semantic_Layer_Vs_Text_To_Sql_2026_Benchmark_Update.md) is where its single number comes from, and 「Make Your AI Better at Data Work with dbt's Agent Skills (260205)」 is the tooling installment of the same argument.

⚠️ **The claim-level delta is nil** — this is audience-tailored repackaging of the governed-semantic-layer-as-AI-interface thesis into a starter checklist, with no new argument, no code, and its one statistic borrowed. What makes it worth keeping is the **specificity of the prescriptions**: the piece commits to concrete scope (5–10 metrics, 3–5 sentence headers) and, more usefully, to a *shape* for the annotation — deliberately loose prose rather than typed structure.

- **prev** [Semantic Layers for Reliable LLM-Powered Data Analytics: A Paired Benchmark of Accuracy and Hallucination Across Three Frontier Models](../nl2sql/260428_Paper_Semantic_Layers_Reliable_LLM_Powered_Data_Analytics_Paired_Benchmark.md) · 260428
- **next** [From analytics engineer to context engineer](260806_Blog_From_Analytics_Engineer_To_Context_Engineer.md) · 260806 — same org, same reframe two months later and stronger, with its own token-economics data
- **next** [dbt_context_engineering: modeling the context your AI agents read](260916_Blog_Dbt_Context_Engineering_Modeling_The_Context_Your_AI_Agents_Read.md) · 260916 — dbt Labs turns its context-engineering-as-analytics-engineering reframe into a shipped package
- **next** [Have dbt skills been bitter lesson'd?](../agent_engineering/261030_Blog_Have_Dbt_Skills_Been_Bitter_Lessond.md) · 261030 — dbt Labs' own case for writing context for agents, narrowed: generic dbt know-how is already in the model, while team process and data invariants still earn a skill
- **empirical_backup** [Semantic Layer vs. Text-to-SQL: 2026 Benchmark Update](../nl2sql/260407_Blog_Semantic_Layer_Vs_Text_To_Sql_2026_Benchmark_Update.md) · 260407

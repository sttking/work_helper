# Introducing Spotter: Your AI Analyst

**Source** ThoughtSpot · 2024-11-13 · [original](https://www.thoughtspot.com/blog/introducing-spotter-ai-analyst) · **Sumeet Arora, Chief Development Officer** (ThoughtSpot) — H1 on the page is *"Introducing Spotter: ThoughtSpot's AI Analyst **for everyone**"*
**Difficulty** L3 · **Verdict** CORE
> 🔴 **Four named components in this document do not appear in the post.** Occurrence counts: **`PromptIQ` 0**, **`TML` / `ThoughtSpot Modeling Language` 0**, **`SpotterViz` / `SpotterModel` / `SpotterCode` 0**, **`RAG` 0** (the single hit is "leve**rag**e"). Also **`patent` 0** — "patented search tokens" is asserted three times and never stated by the source — and **`hallucinat` 0**; the post's own phrasing is *"a number of cited errors with text-to-SQL, all of which Spotter stopgaps."*
>
> ⚠️ **"AI Trust Layer" is not a component name.** The post has a subsection titled **"AI trust"** (lowercase) inside its BARQ discussion, not a named architectural layer.
>
> ✅ Everything else verifies verbatim, including *"LLMs are built for translation—not SQL generation"*, *"If relational search tokens are correct, SQL is 100% accurate"*, BARQ's expansion and its three named challenges, and the token→join-path→ratio/growth/percentage/cohort→SQL pipeline.

## Summary

- ThoughtSpot unveils Spotter, an agentic AI analyst whose architecture differs fundamentally from conventional Text-to-SQL approaches.
- Natural language is first translated into relational search tokens and SQL is then generated deterministically — "LLMs are built for translation, not SQL generation".
- A BARQ reasoning layer classifies and routes questions, and every NL→token translation is stored on file for analysts to review, so users can verify the query intent.

## Progression
Against the vendor mainstream, in which a multi-LLM pipeline generates SQL directly on top of a semantic model, ThoughtSpot presents a fundamentally different 2-stage architecture in which the LLM does not generate SQL directly but first translates into patented search tokens and then deterministically generates SQL. It differentiates itself by structurally avoiding hallucination by confining the LLM's role to translation. The core is a 2-stage approach that, instead of converting natural language directly to SQL, first translates into ThoughtSpot's patented relational search tokens and then deterministically generates SQL. A BARQ (Business Augmented Reasoning for Questions) reasoning layer classifies questions and routes to the appropriate agent, while RAG, PromptIQ, and the AI Trust Layer handle business-context injection and governance in a multi-layered structure. The LLM is used only for translation, and SQL generation is performed deterministically by the search engine, which they claim structurally avoids the hallucination problem.

- **next** [Understanding Looker's Conversational Analytics API](250825_Looker_Conversational_Analytics_API.md) · 250825
- **next** [Open Source MetricFlow: Governed Metrics to Power Trustworthy AI and Agents](251218_blog_dbt_open_source_metricflow_governed_metrics.md) · 251218
- **peer** [Bounded Semantic Planning and Deterministic Compilation for Reliable Enterprise Text-to-SQL](260817_Paper_Bounded_Semantic_Planning_And_Deterministic_Compilation_For_Reliable_Enterprise_Text_To_SQL.md) · 260817 · [Iteration Without Elaboration: A Simple ReAct Architecture Suffices for Text-to-SQL Generation](260823_Paper_Iteration_Without_Elaboration_A_Simple_ReAct_Architecture_Suffices_For_Text_To_SQL_Generation.md) · 260823

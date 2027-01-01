# How we built an internal data analytics agent

**Source** GitHub · 2026-06-19 · [original](https://github.blog/ai-and-ml/github-copilot/how-we-built-an-internal-data-analytics-agent/) · Matteo Vasirani, Cynthia Joseph (GitHub)
**Difficulty** L3 · **Verdict** KEEP

## Summary
- GitHub built Qubot, a Copilot-based analytics agent that lets internal employees query the data warehouse in natural language.
- Its lesson: the dominant lever for accuracy and speed is neither the model nor the orchestration but a well-curated federated semantic-context layer, tiered Bronze/Silver/Gold by data maturity.
- Curated context is claimed to return the right answer 3× faster, and every context change is gated by an offline eval before it ships — making analytics documents first-class in data modeling.

## Progression
This post sits in the flow of validating, with internal operational data, the proposition that in enterprise NL2SQL "the dominant lever of accuracy is not the model but an expert-curated context layer." [The Missing Context Layer for AI Agents Over Business Data](260402_blog_wren_ai_missing_context_layer_ai_agents_business_data.md) declared from the vendor (Wren AI) side that "what's missing for agents over business data is a context layer," and [Encoding Your Domain Expert: The Context Layer Behind Spotify's Data Assistant](260610_Blog_Encoding_Your_Domain_Expert_The_Context_Layer_Behind_Spotifys_Data_Assistant.md) validated that declaration with Spotify's internal operation (expert-curated cluster model, query-log mining, 87.5% reject rate). This post extends that flow to another GitHub in-house deployment — with a Bronze/Silver/Gold **3-tier federated** structure and the quantitative claim "curated context = 3× faster correct answer" — pulling context-curation onto the *speed* axis as well. On automatic context mining, [Mining Your Query History to Build Semantic Models with AI](260423_blog_snowflake_mining_query_history_semantic_models_ai.md) argued an optimism for automatic query-history mining, whereas GitHub and Spotify both converge toward placing a **human curation gate (context agent + template standardization)**.

- **prev** [The Missing Context Layer for AI Agents Over Business Data](260402_blog_wren_ai_missing_context_layer_ai_agents_business_data.md) · 260402 — vendor missing-context-layer thesis to in-house validation
- **prev** [Semantic Layer vs. Text-to-SQL: 2026 Benchmark Update](260407_Blog_Semantic_Layer_Vs_Text_To_Sql_2026_Benchmark_Update.md) · 260407
- **rival** [Mining Query History to Build Better Semantic Models for AI](260423_blog_snowflake_mining_query_history_semantic_models_ai.md) · 260423 — auto query-history mining vs human curation
- **peer** [Encoding Your Domain Expert: The Context Layer Behind Spotify's Data Assistant](260610_Blog_Encoding_Your_Domain_Expert_The_Context_Layer_Behind_Spotifys_Data_Assistant.md) · 260610 · [How Stripe Built their Knowledge AI Platform: A Company-Wide AI Agent on Deep Agents, Live in 1 Week](../agent_engineering/260803_Blog_How_Stripe_Built_Their_Knowledge_AI_Platform_Company_Wide_AI_Agent_On_Deep_Agents.md) · 260803
- **see also** [Snowflake Horizon Context: The Governed Context Layer for AI, BI and Apps](260602_Blog_Snowflake_Horizon_Context_Governed_Context_Layer.md) · 260602

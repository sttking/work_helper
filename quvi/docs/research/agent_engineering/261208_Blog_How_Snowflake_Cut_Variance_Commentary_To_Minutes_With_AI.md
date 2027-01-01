# How Snowflake Cut Variance Commentary to Minutes with AI

**Source** Snowflake · 2026-12-08 · [original](https://www.snowflake.com/en/blog/ai-variance-commentary/) · Emily Ho, Vishal Rathi, Ravina Sangtani
**Difficulty** L2 · **Verdict** KEEP

## Summary
- Snowflake's month-end flux analysis keeps thresholds, driver attribution and calculations in rules-based SQL and config; AI drafts only the narrative, after the rules have found the drivers.
- "No evidence, no sentence": if the rules find no material driver, no sentence is written and the gap is flagged; an accountant edits and signs off every commentary before it is filed.
- Signed-vs-draft edits are stored as fact/tone/structure fixes and fed into the next close's prompts. First drafts for 450+ accounts drop from 2-4 h to under 5 min; no accuracy measure is given.

## Progression
[「Bounded LLM Reasoning: A Neuro-Symbolic Blackboard Architecture」(260718)](260718_Paper_Bounded_LLM_Reasoning_Neuro_Symbolic_Blackboard_Architecture_Production_Document_Analysis.md) kept a tax ledger in symbolic knowledge sources and called the LLM only for narrow interpretation, and [「How Databricks Uses AI to Accelerate Incident Investigation」(260824)](260824_Blog_How_Databricks_Uses_AI_To_Accelerate_Incident_Investigation.md) ran deterministic checks before reasoning and tied each conclusion to evidence. Snowflake's month-end close applies the same split to finance and states it as a writing rule: rules find the material drivers, the model writes only the narrative, and an account with no driver gets a flag instead of a sentence. What it adds to the line is the human end: an accountant signs every commentary, and the signed-versus-draft edits come back as typed fixes in the next close's prompts, where [「Human judgment in the agent improvement loop」(260409)](../agent_evaluation/260409_blog_human_judgment_agent_improvement_loop.md) would spend that judgment on evaluators instead. Only time saved is reported, not accuracy.

- **prev** [Bounded LLM Reasoning: A Neuro-Symbolic Blackboard Architecture for Production Document Analysis](260718_Paper_Bounded_LLM_Reasoning_Neuro_Symbolic_Blackboard_Architecture_Production_Document_Analysis.md) · 260718 — Bounded LLM Reasoning lets symbolic knowledge sources own a tax ledger and calls the LLM only for narrow interpretation; Snowflake's close keeps thresholds and driver attribution in rules-based SQL and gives the LLM only the narrative
- **prev** [How Databricks Uses AI to Accelerate Incident Investigation](260824_Blog_How_Databricks_Uses_AI_To_Accelerate_Incident_Investigation.md) · 260824 — Databricks runs deterministic checks before open-ended reasoning and links every conclusion to raw evidence; Snowflake's no-evidence-no-sentence rule writes nothing when the rules find no material driver
- **see also** [Human judgment in the agent improvement loop](../agent_evaluation/260409_blog_human_judgment_agent_improvement_loop.md) · 260409

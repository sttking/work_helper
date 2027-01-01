# IBM Text-to-SQL Generator Tops Leaderboard

**Source** IBM Research · 2024-07-11 · [original](https://research.ibm.com/blog/granite-LLM-text-to-SQL) · **Kim Martineau** (byline), IBM Research. Researchers quoted in the post: **Michael Glass** ("an LLM researcher who led IBM's text-to-SQL team"), **Lisa Amini** ("a research director… who led the team that developed the data enrichment technologies and SQL generator"), **Daniel Weidele** ("led the team that developed the conversational GUI, or CGUI")
**Difficulty** L3 · **Verdict** CORE

## Summary
- IBM Research's ExSL+granite-20b-code reached #1 on the leaderboard with 68% execution accuracy on the BIRD benchmark.
- The core innovation is Extractive Schema Linking (ExSL): schema-element relevance is predicted by token-level classification rather than generation, gaining 7x speed and higher accuracy at once.
- Three Granite 20B-based fine-tuned models handle each stage of the pipeline.

## Progression
Within the schema-linking line, [RESDSQL (230212)](230212_RESDSQL_Decoupling_Schema_Linking_And_Skeleton_Parsing.md) established linking as a stage separable from SQL generation, and [SQL-to-Schema (240515)](240515_SQL_to_Schema_Enhances_Schema_Linking_Text_to_SQL.md) inverted its order (SQL→Schema) — but both keep the linker *generative*, emitting the relevant schema elements as tokens. IBM's ExSL changes the mechanism rather than the arrangement: schema relevance is predicted as a token-level classification over the input encoding, so nothing is generated at all — 7× faster, with the precision/recall trade-off exposed as an explicit knob instead of being implicit in decoding. It is the first entry in this line to beat the generative formulation on both speed and accuracy simultaneously (BIRD 68% EX, #1 as of 2024-07-01). On the training axis, [Improving Text2SQL Performance on Databricks (240513)](240513_Databricks_Improving_Text2SQL.md) two months earlier tuned a single generalist model end-to-end with QLoRA; IBM instead fine-tunes three Granite-20B specialists, one per pipeline stage.

- **prev** [RESDSQL: Decoupling Schema Linking and Skeleton Parsing for Text-to-SQL](230212_RESDSQL_Decoupling_Schema_Linking_And_Skeleton_Parsing.md) · 230212 — NL-9: RESDSQL separates schema linking as a stage; ExSL changes its mechanism to extractive classification
- **prev** [SQL-to-Schema Enhances Schema Linking in Text-to-SQL](240515_SQL_to_Schema_Enhances_Schema_Linking_Text_to_SQL.md) · 240515 — NL-9: SQL-to-Schema inverts linking order but stays generative; ExSL replaces generation with token-level classification
- **prev** [Improving Text2SQL Performance with Ease on Databricks](240513_Databricks_Improving_Text2SQL.md) · 240513 — single generalist QLoRA tune vs three per-stage Granite-20B specialists
- **next** [Arctic Text2SQL: ExCoT for Execution-Guided Chain-of-Thought Optimization](250402_Arctic_Text2SQL_ExCoT.md) · 250402
- **next** [The Power of RLVR: Training a Leading SQL Reasoning Model](250901_Databricks_RLVR_SQL_Reasoning_Model.md) · 250901
- **next** [Open-Sourcing the Best Local Text-to-SQL System](251002_Contextual_AI_Open_Source_Text2SQL.md) · 251002
- **rival** [AttnLink: Turning Attention into Schema Links for Text-to-SQL](260801_Paper_AttnLink_Turning_Attention_Into_Schema_Links_For_Text_To_SQL.md) · 260801 — same precision/recall knob without ExSL's trained classifier head

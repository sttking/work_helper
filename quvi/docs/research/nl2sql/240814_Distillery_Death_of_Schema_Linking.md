# The Death of Schema Linking? Text-to-SQL in the Age of Well-Reasoned Language Models (Distillery)

**Source** arXiv · 2024-08-14 · [original](https://arxiv.org/abs/2408.07702) · Karime Maamari¹, Fadhil Abubaker¹, Daniel Jaroslawicz¹, Amine Mhedhbi² — ¹ **Distyl AI**, ² Polytechnique Montréal
**Difficulty** L2 · **Verdict** CORE
> ⚠️ **Vendor provenance / conflict of interest**: three of four authors are at **Distyl AI**, a commercial Text-to-SQL vendor, and the paper *is* their leaderboard submission ("our approach ranks first"). The provocative title is a marketing-adjacent framing of a result whose own conclusion section walks it back. Read the experiments (which are careful and well-instrumented) rather than the title.

## Abstract

**Since [RESDSQL(230212)](230212_RESDSQL_Decoupling_Schema_Linking_And_Skeleton_Parsing.md), schema linking has become an essential step in the NL2SQL pipeline,** but this work demonstrates that recent LLMs can accurately leverage relevant elements even when a large amount of irrelevant schema elements are present, **raising the question of whether schema linking is necessary**. When the schema fits in the context window, it omits schema linking entirely and instead adopts augmentation, selection, and correction techniques. Achieved **71.83%** EX on the BIRD benchmark, ranking #1 at the time.

## Progression
- **prev** [Proton: Probing Schema Linking Information from Pre-trained Language Models for Text-to-SQL Parsing](220614_Proton_Probing_Schema_Linking_Pre_Trained_Language_Models.md) · 220628
- **prev** [RESDSQL: Decoupling Schema Linking and Skeleton Parsing for Text-to-SQL](230212_RESDSQL_Decoupling_Schema_Linking_And_Skeleton_Parsing.md) · 230212
- **next** [E-SQL: Direct Schema Linking via Question Enrichment in Text-to-SQL](240925_E_SQL_Direct_Schema_Linking_Question_Enrichment.md) · 240925
- **next** [RSL-SQL: Robust Schema Linking in Text-to-SQL Generation](241031_RSL_SQL_Robust_Schema_Linking_Text_to_SQL.md) · 241031
- **next** [Schema-R1: A Reasoning Training Approach for Schema Linking](250613_Schema_R1_Reasoning_Training_For_Schema_Linking.md) · 250613 — NL-9: answers the drop-schema-linking provocation by training the filter's reasoning rather than removing the stage
- **next** [LinkAlign: Scalable Schema Linking for Real-World Large-Scale Multi-Database Text-to-SQL](250324_LinkAlign_Scalable_Schema_Linking_Real_World_Large_Scale_Multi_Database.md) · 250324 — LinkAlign voids Distillery's "schema fits the context window" premise at multi-DB scale (Abstract + differentiation row)
- **next** [Is Long Context All You Need? Leveraging LLM's Extended Context for NL2SQL](250121_Is_Long_Context_All_You_Need_NL2SQL.md) · 250121 — Distillery's qualitative "drop schema linking once the schema fits" premise turned into a per-context-type contribution + token-cost measurement (new differentiation-table row + Abstract progression sentence)
- **next** [AutoLink: Autonomous Schema Exploration for Scalable Schema Linking](251121_AutoLink_Autonomous_Schema_Exploration_For_Scalable_Schema_Linking.md) · 251121 — AutoLink reaffirms schema linking is needed at 3000+ column scale, where Distillery's 'schema fits in context' premise breaks
- **next** [CORE-T: Coherent Retrieval of Tables for Text-to-SQL](260119_CORE_T_Coherent_Retrieval_Of_Tables.md) · 260119 — CORE-T's coherent table retrieval is a direct rebuttal of Distillery's 'schema linking is dead' claim on large schemas
- **rival** [SQL-to-Schema Enhances Schema Linking in Text-to-SQL](240515_SQL_to_Schema_Enhances_Schema_Linking_Text_to_SQL.md) · 240515 — NL-9 opposing remedies: Distillery says omit schema linking; SQL-to-Schema says keep it but invert the order (esp. for small models)
- **rival** [CHS-SQL: A Text-to-SQL approach based on Confidence-Guided Heuristic Search Schema Linking process](260617_Paper_CHS_SQL_Confidence_Guided_Heuristic_Search_Schema_Linking.md) · 260617 — skip schema linking on a strong model vs linking is the dominant error term for an SLM
- **see also** [OraPlan-SQL: A Planning-Centric Framework for Complex Bilingual NL2SQL Reasoning](251027_OraPlan_SQL_Planning_Centric_Framework_Complex_Bilingual_NL2SQL.md) · 251027

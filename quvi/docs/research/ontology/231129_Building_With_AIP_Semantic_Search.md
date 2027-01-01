# Building with Palantir AIP: Semantic Search

**Source** Palantir · 2023-11-29 · [original](https://blog.palantir.com/building-with-palantir-aip-semantic-search-dc3adf40f6a6) · **"By Chad Wahlquist, Palantir Forward Deployed Architect"** (byline verbatim), Palantir Blog. **6 min read**
**Difficulty** L2 · **Verdict** CORE
> ⚠️ **Filename/date pattern across the Palantir series — now four documents.** This one (`231129_` → actual **2023-11-22**), [OOSD](251124_Ontology_Oriented_Software_Development.md) (`251124_` → **2024-01-22**), [Logic Tools](251124_Building_With_AIP_Logic_Tools_RAG_OAG.md) (`251124_` → **2024-01-31**), and the Data Tools instalment (`240207_` → **2023-12-04**). Renaming is a mover-pays structural change (`build_catalog.py mv`) affecting many inbound links, so it remains flagged for a single series-wide decision rather than done piecemeal.

## Summary
- The thesis is unlocking unstructured enterprise text — ticketing systems, emails, documents — without duplicating data systems or spending months stitching tools together.
- Seven stages over BigQuery trouble tickets: Virtual Tables → embeddings → Pipeline Builder → ontology vector store → KNN search → AIP Logic → a Workshop app.
- The embedding is just another property of an ontology object type, so search is an ordinary object-set query — no separate vector DB, but the search itself is hand-written TypeScript.

## Progression
If [「Ontology: Finding Meaning in Data」](230414_Ontology_Finding_Meaning_In_Data.md) defined the concept of the ontology and its service requirements, this piece provides the first hands-on walkthrough of actually building semantic search on top of that ontology.

- **prev** [Ontology: Finding Meaning in Data](230414_Ontology_Finding_Meaning_In_Data.md) · 230414
- **next** [Building with AIP: Data Tools for RAG/OAG](240207_Building_With_AIP_Data_Tools_RAG_OAG.md) · 240207
- **next** [Building with AIP: Logic Tools for RAG/OAG](251124_Building_With_AIP_Logic_Tools_RAG_OAG.md) · 251124
- **next** [Building with AIP: The Ontology SDK](251125_Building_With_AIP_Ontology_SDK.md) · 251125
- **next** [Reducing Hallucinations with the Ontology in Palantir AIP](250806_Reducing_Hallucinations_With_Ontology.md) · 250806
- **next** [Connecting AI to Decisions with the Palantir Ontology](251124_Connecting_AI_To_Decisions_With_Ontology.md) · 251124
- **next** [Ontology-Oriented Software Development](251124_Ontology_Oriented_Software_Development.md) · 251124
- **next** [How a Semantic View Should Be Built](260506_Blog_how_a_semantic_view_should_be_built_snowflake.md) · 260506

# Building with Palantir AIP: Logic Tools for RAG/OAG

**Source** Palantir · 2025-11-24 · [original](https://blog.palantir.com/building-with-palantir-aip-logic-tools-for-rag-oag-fdaf8938d02e) · Chad Wahlquist (Palantir Forward Deployed Architect), on the Palantir Blog — **a written companion to a video walkthrough** ("In this video, we're continuing our dive into Ontology Augmented Generation"), part of the *Building with AIP* series. 8 min read
**Difficulty** L3 · **Verdict** CORE
> ⚠️ **Filename/date mismatch — and it is a pattern across this Palantir series, not a one-off.** This file is named `251124_…` (and the catalog id embeds that path) but the post is dated **2024-01-31**. The sibling instalment [Data Tools](240207_Building_With_AIP_Data_Tools_RAG_OAG.md) shows the same shape: filename `240207_`, body date **2023-12-04**. Note that the two *body* dates are mutually consistent and match this article's own account of the ordering — it repeatedly refers back to the data-tools post ("In the previous video, we built an application…", "Last time, we demonstrated how AIP Logic allows us to equip the LLM with an Ontology-driven data tool") — so **the body dates are right and the filename prefixes are wrong**, in at least these two files. That suggests the prefixes record intake date rather than publication date for this series.
>
> Correcting the filenames is a structural change under the mover-pays recipe (`python3 docs/research/scripts/build_catalog.py mv` — git mv + catalog id/file/related refs + inbound-link rewrite). **136 markdown files reference this filename**, so it is flagged here rather than performed, and it should be decided for the series as a whole rather than one document at a time.

## Summary
- LLMs reason contextually but compute badly, so AIP has them delegate forecasting and optimization to enterprise logic assets exposed as invokable Logic Tools instead of imitating the computation.
- The Model Adapter standardizes a model's outputs for the platform, so an asset built in-platform, imported, or hosted by a third party becomes callable regardless of where it was developed.
- Roughly half the piece is ModelOps — modeling objectives as mission control, uniform candidate evaluation, sandbox→staging→production promotion — the governance that makes the delegation trustworthy.

## Progression
Where [「Building with AIP: Data Tools for RAG/OAG」](240207_Building_With_AIP_Data_Tools_RAG_OAG.md) covered the data side of OAG (HyperAuto, Pipeline Builder, Data Health), this piece is its companion post, completing the logic side of OAG — the Model Adapter pattern, deterministic tool delegation, and the Data-Logic-Action pipeline.

- **prev** [Building with AIP: Semantic Search](231129_Building_With_AIP_Semantic_Search.md) · 231129
- **prev** [Building with AIP: Data Tools for RAG/OAG](240207_Building_With_AIP_Data_Tools_RAG_OAG.md) · 240207
- **prev** [Reducing Hallucinations with the Ontology in Palantir AIP](250806_Reducing_Hallucinations_With_Ontology.md) · 250806
- **next** [From Prototype to Production: Engineering Responsible AI #3](../agent_evaluation/260201_From_Prototype_To_Production_Responsible_AI.md) · 260201
- **next** [Building with AIP: The Ontology SDK](251125_Building_With_AIP_Ontology_SDK.md) · 251125
- **next** [A Better Conversation: Palantir's CSE Pt 1](251126_Customer_Service_Engine_Pt1.md) · 251126
- **next** [Turning Conversation into Action: CSE Pt 2](251126_Customer_Service_Engine_Pt2.md) · 251126
- **next** [Shifting the Enterprise Ontology Paradigm: From the Semantic Web to Palantir](251225_blog_enterprise_ontology_paradigm_semantic_web_to_palantir.md) · 251225
- **peer** [Connecting AI to Decisions with the Palantir Ontology](251124_Connecting_AI_To_Decisions_With_Ontology.md) · 251124 · [Ontology-Oriented Software Development](251124_Ontology_Oriented_Software_Development.md) · 251124

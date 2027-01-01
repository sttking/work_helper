# STRATOS: Bridging the Symbolic-to-Numeric Gap in Spatio-Temporal Text-to-SQL for Meteorological Data

**Source** arXiv preprint · 2026-07-03 · [original](https://arxiv.org/abs/2607.03501) · Yi Zhang, Farhad Nooralahzadeh, Jonathan Fürst, Fabio Scherrer, Kurt Stockinger (**Zurich University of Applied Sciences / ZHAW** — the ScienceBenchmark/NL2SQL line); Antonis Bezes, Vassiliki Kotroni (**National Observatory of Athens** — meteorology domain experts)
**Difficulty** L3 · **Verdict** CORE

## Abstract

General-purpose text-to-SQL fails on meteorological data (EU Copernicus, petabyte-scale NetCDF/GRIB) because of a "Symbolic-to-Numeric" gap: users ask about *"heat waves in Athens"*, but the database holds raw numeric grids with no such symbols. STRATOS (Spatio-Temporal Resolution Agent for Text-to-SQL) intercepts the natural-language question **before SQL generation** and resolves spatial and semantic ambiguity deterministically: fuzzy domain concepts are grounded through a **localized OWL/RDF ontology** (heat wave → "daily max temperature ≥35°C for ≥3 consecutive days"), spatial entities are resolved via external knowledge bases (Wikidata/OpenStreetMap → bounding boxes, multi-polygons). A **complexity-aware query rewriter** then refactors expensive spatial predicates, cutting execution times from hours to seconds. The paper also releases the STRATOS Evaluation Workload: 7,520 expert-designed query pairs stressing scalability and symbolic-to-numeric translation.

## Progression
- **peer** [CLINSQL: Patient-Similarity Cohort Reasoning in Clinical Text-to-SQL](260114_CLINSQL_Patient_Similarity_Cohort_Reasoning.md) · 260114
- **see also** [Unlocking the Power of Text-to-SQL: How Metadata Makes the Difference](250305_blog_waii_metadata_knowledge_graph_text_to_sql.md) · 250305

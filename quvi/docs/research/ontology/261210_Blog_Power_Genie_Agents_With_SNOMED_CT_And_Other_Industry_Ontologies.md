# Power Genie Agents with SNOMED CT and other industry ontologies

**Source** Databricks · 2026-12-10 · [original](https://www.databricks.com/blog/power-genie-agents-snomed-ct-and-other-industry-ontologies) · Christopher Messer, Michael McCarthy, Yen Low
**Difficulty** L3 · **Verdict** CORE

## Summary
- SNOMED CT loaded into Unity Catalog as tables (concepts, synonyms, is_a, ancestor closure) lets a Genie Agent expand a condition to its subtypes with a plain SQL join, no graph DB or custom tool.
- On 100 OHDSI phenotypes asked by name, 3 runs each over 10k Synthea patients, exact-cohort accuracy rose from 63% to 86% and mean F1 from 0.82 to 0.93 (p=0.0002).
- Without it, accuracy fell from 82% (one code) to 17% (six or more) via missed subtypes and over-inclusion. The closure is NLM's published file; the data is synthetic and SNOMED-only.

## Progression
[「Ontology-Grounded Reasoning with Cortex Agents」(260525)](260525_blog_snowflake_ontology_grounded_cortex_agents.md) found that data-layer preprocessing, not runtime tooling, carried most of an ontology's gain for a data agent, and [「Genie One Accuracy: Why Curated Agents Need Governed Context」(261119)](261119_Blog_Genie_One_Accuracy_Why_Curated_Agents_Need_Governed_Context.md) split governed context from curated agents on a fictional insurer. In both, the vendor wrote the ontology. Here it is a published industry standard loaded as Unity Catalog tables and read with a plain SQL join, and the test set is public: 100 OHDSI phenotypes over synthetic Synthea patients, where exact-cohort accuracy rises from 63% to 86%. The failure it removes grows with the number of codes a condition spans, which is the coding-system difficulty [「Patient-Similarity Cohort Reasoning in Clinical Text-to-SQL」(260114)](../nl2sql/260114_CLINSQL_Patient_Similarity_Cohort_Reasoning.md) counts among what makes clinical text-to-SQL hard.

- **prev** [Genie One Accuracy: Why Curated Agents Need Governed Context](261119_Blog_Genie_One_Accuracy_Why_Curated_Agents_Need_Governed_Context.md) · 261119 — Genie One Accuracy split governed context from curated agents on a fictional insurer; the SNOMED CT post adds a published industry ontology as governed tables and measures it on 100 public OHDSI phenotypes (exact-cohort accuracy 63% to 86%)
- **prev** [Ontology-Grounded Reasoning with Cortex Agents](260525_blog_snowflake_ontology_grounded_cortex_agents.md) · 260525 — Snowflake found data-layer preprocessing, not runtime tooling, carried most of an ontology's gain; Databricks goes further down that route, a SNOMED CT ancestor closure read with a plain SQL join and no graph database or custom tool
- **see also** [CLINSQL: Patient-Similarity Cohort Reasoning in Clinical Text-to-SQL](../nl2sql/260114_CLINSQL_Patient_Similarity_Cohort_Reasoning.md) · 260114

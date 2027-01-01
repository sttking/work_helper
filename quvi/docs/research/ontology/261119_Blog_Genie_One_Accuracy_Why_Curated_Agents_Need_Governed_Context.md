# Genie One Accuracy: Why Curated Agents Need Governed Context

**Source** Databricks · 2026-11-19 · [original](https://www.databricks.com/blog/genie-one-accuracy-why-curated-agents-need-governed-context) · Richa Sethi
**Difficulty** L3 · **Verdict** CORE

## Summary
- Vendor-run study on a fictional insurer (125 questions, 3 runs each) via Genie One: tables only 64%, curated agents 83%, governed layer alone 83%, both combined 95%.
- Metric Views, Domains and Pages took definition questions to 100% on either path; agents carried document questions (docs+data 97% vs 42%). Retail replication (49 questions): 54% to 82%.
- Defining a measure once in a Metric View updated all answers when Underwriting changed its loss ratio, but agents queried directly still used the old formula (92%).

## Progression
- **prev** [Operationalizing Genie Ontology in Your Data Stack](260901_Blog_Operationalizing_Genie_Ontology_In_Your_Data_Stack.md) · 260901 — The earlier Genie ontology post argues modeling first; this post adds the first quantitative split of curated agent versus governed layer.
- **prev** [Governance beyond security: knowledge, context & ontology on the lakehouse](260903_Blog_Governance_Beyond_Security_Knowledge_Context_And_Ontology_On_The_Lakehouse.md) · 260903 — Governance-context argument without numbers; the accuracy study measures it.
- **next** [Power Genie Agents with SNOMED CT and other industry ontologies](261210_Blog_Power_Genie_Agents_With_SNOMED_CT_And_Other_Industry_Ontologies.md) · 261210 — Genie One Accuracy split governed context from curated agents on a fictional insurer; the SNOMED CT post adds a published industry ontology as governed tables and measures it on 100 public OHDSI phenotypes (exact-cohort accuracy 63% to 86%)

# Patient-Similarity Cohort Reasoning in Clinical Text-to-SQL

**Source** arXiv · 2026-01-14 · [original](https://arxiv.org/abs/2601.09876) · Yifei Shen, Yilun Zhao, Justice Ou, Tinglin Huang, Arman Cohan (Yale University)
**Difficulty** L4 · **Verdict** CORE

## Abstract

**Following the line where [EHRSQL (230116)](230116_EHRSQL_Practical_Text_to_SQL_Electronic_Health_Records.md) presented the pioneering benchmark for EHR NL2SQL, this work introduces fine-grained evaluation of clinical NL2SQL.**

Text-to-SQL in the clinical domain demands fundamentally different challenges from general NL2SQL, including heterogeneous EHR tables, time windows, and patient-similarity cohort reasoning. This paper introduces **ClinSQL**, a benchmark consisting of **633 expert-annotated tasks** based on MIMIC-IV v3.1 data. ClinSQL requires multi-table JOINs, clinically meaningful filtering, exploration of schema metadata and clinical coding systems, and multi-step query synthesis. Evaluating 22 commercial/open-source models under Chain-of-Thought self-refinement, GPT-5-mini achieves the best performance with a 74.7% execution score, DeepSeek-R1 records the best open-source result at 69.2%, and Gemini-2.5-Pro drops sharply from 85.5% on Easy to 67.2% on Hard — showing that even state-of-the-art models still have a substantial gap to reach clinical reliability.

## Progression
- **prev** [EHRSQL: A Practical Text-to-SQL Benchmark for Electronic Health Records](230116_EHRSQL_Practical_Text_to_SQL_Electronic_Health_Records.md) · 230116
- **next** [FD-NL2SQL: Feedback-Driven Clinical NL2SQL that Improves with Use](260417_FD_NL2SQL_Feedback_Driven_Clinical_NL2SQL_Improves_With_Use.md) · 260417
- **next** [CBR-to-SQL: Rethinking Retrieval-based Text-to-SQL using Case-based Reasoning in the Healthcare Domain](260305_CBR_to_SQL_Case_Based_Reasoning_Healthcare_Text_to_SQL.md) · 260305
- **peer** [STRATOS: Bridging the Symbolic-to-Numeric Gap in Spatio-Temporal Text-to-SQL for Meteorological Data](260703_Paper_STRATOS_Bridging_Symbolic_To_Numeric_Gap_Spatio_Temporal_Text_To_SQL_Meteorological_Data.md) · 260703
- **see also** [Power Genie Agents with SNOMED CT and other industry ontologies](../ontology/261210_Blog_Power_Genie_Agents_With_SNOMED_CT_And_Other_Industry_Ontologies.md) · 261210

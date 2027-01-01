# A Benchmark to Understand the Role of Knowledge Graphs on Large Language Model's Accuracy for Question Answering on Enterprise SQL Databases

**Source** arXiv preprint (GRADES-NDA 2024) · 2023-11-13 · [original](https://arxiv.org/abs/2311.07509) · Juan F. Sequeda, Dean Allemang, Bryon Jacob (data.world)
**Difficulty** L3 · **Verdict** CORE

## Abstract

The paper argues that existing Text-to-SQL benchmarks (Spider, WikiSQL, KaggleDBQA) are misaligned with enterprise reality on three counts: they overlook the complex schemas of enterprise domains, they omit the reporting/metric/KPI questions that actually drive operations, and they carry no **business context layer** — metadata, mappings, ontologies. To close that gap the authors introduce a benchmark built from a real standards-body schema (the OMG Property & Casualty insurance data model), 43 enterprise questions classified on a **question complexity × schema complexity** quadrant, and a context layer (OWL ontology + R2RML mappings) that turns the SQL database into a knowledge-graph representation.

The headline result: GPT-4 with a zero-shot prompt directly against the SQL DDL reaches **16.7%** Average Overall Execution Accuracy; the same model asked to write SPARQL over the knowledge-graph representation reaches **54.2%** — roughly 3×. The gap widens rather than closes as the schema gets harder: on both high-schema-complexity quadrants SQL answers **0%** of questions correctly. The authors' conclusion is a call to action — accuracy is bought with *context*, and context must be a first-class managed artifact rather than an ad-hoc one.

## Progression
- **next** [Semantic Layers for Reliable LLM-Powered Data Analytics: A Paired Benchmark of Accuracy and Hallucination Across Three Frontier Models](260428_Paper_Semantic_Layers_Reliable_LLM_Powered_Data_Analytics_Paired_Benchmark.md) · 260428 — 2026 paired accuracy/hallucination benchmark of a semantic layer vs raw schema — the same experiment shape at scale
- **next** [A Text-to-SQL Benchmark for Official Statistics](261124_Paper_A_Text_To_SQL_Benchmark_For_Official_Statistics.md) · 261124 — KG as the business-context key for enterprise SQL: one insurance schema there, 2,000+ code-valued statistical tables here

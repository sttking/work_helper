# Evaluating LLMs in Database Scenarios: A Lifecycle Benchmark for Assessing Their Potential in Core Database Tasks

**Source** arXiv preprint · 2026-08-04 · [original](https://arxiv.org/abs/2608.03794) · Shunfan Zheng, Dongsheng Shi, Yue Li, Xin Yi, Linlin Wang, Gerard de Melo (affiliations not listed on the arXiv abstract page)
**Difficulty** L3 · **Verdict** CORE
- **Source access**: arXiv abstract page only; per-phase task counts, the model roster, and the quantitative result tables are unverified.

## Abstract

The paper argues that "current evaluation benchmarks remain disproportionately fixated on Text-to-SQL tasks, neglecting the holistic Database Lifecycle — from initial schema design to post-deployment maintenance." It introduces **DBLifeBench**, a benchmark that spans five lifecycle phases — **Design, Implementation, Operation, Debugging, Maintenance** — rather than the single query-formulation window that text-to-SQL occupies. Alongside the phase decomposition it proposes **Progressive-Text2SQL**, a task variant in which the query is built up through structured reasoning graphs rather than emitted in one shot. The headline empirical finding is an asymmetry: *general-purpose* models perform in a balanced way across the five phases, whereas *specialized Text-to-SQL models* "suffer from catastrophic forgetting in non-coding phases like design and maintenance" — the specialization that buys query accuracy costs the surrounding lifecycle competence.

## Progression
- **prev** [Natural Language to SQL: State of the Art and Open Problems](250801_NL2SQL_State_Of_The_Art_And_Open_Problems.md) · 250801 — names the lifecycle axis as tutorial prose; this operationalizes it as a scored benchmark
- **peer** [Can AI Agents Answer Your Data Questions? A Benchmark for Data Agents](260321_Data_Agent_Benchmark_DAB.md) · 260321 · [The Case for Text-to-SQL Friendly Logical Database Design](260602_The_Case_For_Text_To_SQL_Friendly_Logical_Database_Design.md) · 260602 · [PLSQLBench: Benchmarking LLM Systems for Executable Procedural Database Programming](260816_Paper_PLSQLBench_Benchmarking_LLM_Systems_For_Executable_Procedural_Database_Programming.md) · 260816

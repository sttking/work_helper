# BIRD-Persona: A Persona-Aware Benchmark for SQL and pandas Analytics Code Generation

**Source** arXiv preprint · 2026-11-21 · [original](https://arxiv.org/abs/2611.28542) · Davin Hill, Pawan Chorasiya, Bhawani S. Leelar, Oren Avram, Robert E. Tillman, Tamer Soliman (Optum)
**Difficulty** L3 · **Verdict** CORE

## Abstract

Production text-to-code systems turn natural-language analytics requests into either SQL or pandas, and existing benchmarks cover both without isolating when the two diverge. BIRD-Persona extends BIRD-Python with novice and expert rewrites of each question. Each task keeps matched SQL and pandas ground truth and adds schema variants and task-structure annotations. The benchmark covers 1,534 tasks, and the evaluation runs nine models for 245,592 evaluations. SQL outperforms pandas for eight of the nine models, with raw gaps of 0.034–0.210. The advantage persists in mixed-effects models that adjust for phrasing, structure, schema representation and question/database heterogeneity. Gemma-4-26B is the one exception, which the authors tentatively attribute to its high SQL execution-error rate. Phrasing specificity is the most consistent predictor of correctness. Expert, schema-explicit prompts reach 0.889 SQL and 0.765 pandas accuracy and help SQL more than pandas. Schema representations have mixed, model-dependent effects. Selected-column burden widens the gap, while subqueries do not. The authors argue that user phrasing should be a controlled benchmark dimension and that the target paradigm is an evaluation dimension, not a formatting choice.

## Progression
The second half of a standalone pair with [Benchmarking Text-to-Python Against Text-to-SQL](260122_Benchmarking_Text_to_Python_Against_Text_to_SQL.md). BIRD-Python attributed the SQL-over-pandas gap to Python's sensitivity to underspecified intent and showed it closing once the missing logic was supplied; BIRD-Persona varies the phrasing itself (novice and expert rewrites) and the schema presentation, and finds the gap persisting under mixed-effects controls, with phrasing specificity the strongest single predictor. The open question it moves is whether the target language is a formatting choice or an evaluation dimension.

- **prev** [Benchmarking Text-to-Python against Text-to-SQL: The Impact of Explicit Logic and Ambiguity](260122_Benchmarking_Text_to_Python_Against_Text_to_SQL.md) · 260122 — extends BIRD-Python with novice/expert rewrites and schema variants; finds the SQL-over-pandas gap persists, where BIRD-Python found it closes once missing logic is supplied

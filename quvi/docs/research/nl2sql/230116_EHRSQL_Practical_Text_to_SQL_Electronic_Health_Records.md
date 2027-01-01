# EHRSQL: A Practical Text-to-SQL Benchmark for Electronic Health Records

**Source** NeurIPS 2022 · 2023-01-16 · [original](https://arxiv.org/abs/2301.07695) · Gyubok Lee, Hyeonji Hwang, Seongsu Bae, Yeonsu Kwon, Woncheol Shin, Seongjun Yang, Minjoon Seo, Jong-Yeup Kim, Edward Choi (KAIST; Yeonsu Kwon - Seoul Women's University; Jong-Yeup Kim - Konyang University College of Medicine)
**Difficulty** L4 · **Verdict** CORE

## Abstract

The first practical Text-to-SQL benchmark for the EHR (Electronic Health Records) domain. Based on natural-language questions collected from **222 hospital staff** — doctors, nurses, insurance reviewers, medical-records teams, etc. — at a university hospital, it builds a total of **24,411 question-SQL pairs** over two open-source EHR databases (**MIMIC-III**, **eICU**). What decisively distinguishes it from prior Text-to-SQL benchmarks is that it **includes both answerable and unanswerable questions**, evaluating not only the model's ability to generate SQL accurately but also its **ability to identify and refuse unanswerable questions**.

Because in the medical domain a wrong SQL execution directly affects patient safety, **reliability** — beyond mere accuracy — becomes the key evaluation axis. To this end, it introduces a prediction-confidence-based abstention mechanism and the F1_ans (answerability classification) and F1_exe (correct execution result) metrics that evaluate it. With 93.2% of questions containing time-related conditions, temporal reasoning is a central challenge, and the benchmark comprises 230 question templates (174 answerable, 56 unanswerable).

## Progression
- **next** [CLINSQL: Patient-Similarity Cohort Reasoning in Clinical Text-to-SQL](260114_CLINSQL_Patient_Similarity_Cohort_Reasoning.md) · 260114
- **next** [CLUES: Disentangling Ambiguity from Instability in Clinical Text-to-SQL](260212_CLUES_Disentangling_Ambiguity_From_Instability.md) · 260212
- **next** [SQaLe: A Large Text-to-SQL Corpus Grounded in Real Schemas](251216_SQaLe_Large_Text_to_SQL_Corpus.md) · 251216
- **next** [FD-NL2SQL: Feedback-Driven Clinical NL2SQL that Improves with Use](260417_FD_NL2SQL_Feedback_Driven_Clinical_NL2SQL_Improves_With_Use.md) · 260417
- **next** [Trajectory-Derived Confidence for Reliable, Resource-Aware Clinical Text-to-SQL Agents](261002_Paper_Trajectory_Derived_Confidence_For_Reliable_Resource_Aware_Clinical_Text_To_SQL_Agents.md) · 261002 — EHRSQL supplies the answerable/unanswerable clinical questions and the stakes-weighted Reliability Score Sentinel optimizes
- **next** [Conversational Interaction for LLM-Based Clinical Text-to-SQL: A User Study with Healthcare Professionals](261031_Paper_Conversational_Interaction_For_LLM_Based_Clinical_Text_To_SQL_User_Study_With_Healthcare_Professionals.md) · 261031 — EHRSQL benchmarks clinical text-to-SQL on fully specified questions; this measures with real clinicians that their own questions need clarification in 24.8% of turns against 1.8% for predefined ones
- **next** [Value-grounded schema-graph reasoning for auditable Text-to-SQL in electronic medical records](261127_Paper_Value_Grounded_Schema_Graph_Reasoning_For_Auditable_Text_To_SQL_In_Electronic_Medical_Records.md) · 261127 — clinical text-to-SQL origin; VGSG-CoT turns from benchmarking clinicians' questions to letting a clinician audit how each query is grounded

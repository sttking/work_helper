# FD-NL2SQL: Feedback-Driven Clinical NL2SQL that Improves with Use

**Source** arXiv 2604.15646 · 2026-04-17 · [original](https://arxiv.org/abs/2604.15646) · Suparno Roy Chowdhury, Tejas Anvekar, Manan Roy Choudhury, Muhammad Ali Khan, Kaneez Zahra Rubab Khakwani, Mohamad Bassam Sonbol, Irbaz Bin Riaz, Vivek Gupta
**Difficulty** L2 · **Verdict** CORE

## Abstract

**The next step in the EHR/clinical NL2SQL progression that runs through [EHRSQL (230116)](230116_EHRSQL_Practical_Text_to_SQL_Electronic_Health_Records.md) · [CLINSQL (260114)](260114_CLINSQL_Patient_Similarity_Cohort_Reasoning.md) · [CLUES (260212)](260212_CLUES_Disentangling_Ambiguity_From_Instability.md) · [CBR-to-SQL (260305)](260305_CBR_to_SQL_Case_Based_Reasoning_Healthcare_Text_to_SQL.md), this paper addresses clinical NL2SQL as a *continuously self-improving* deployed assistant.**

Clinicians exploring an oncology trial repository frequently need ad-hoc multi-constraint queries spanning biomarker, endpoint, intervention, and time, but writing the SQL requires schema expertise. FD-NL2SQL is a feedback-driven clinical NL2SQL assistant for a SQLite-based oncology DB. It decomposes the NL question into predicate-level sub-questions, retrieves expert-verified NL2SQL exemplars via sentence embeddings, and synthesizes SQL conditioned on the decomposition/exemplar/schema (with a post-processing validity check). To improve with use, it integrates two update signals: (i) clinician-approved edited SQL is added to the exemplar bank, and (ii) lightweight SQL augmentation based on atomic mutation keeps a variant only when it returns a non-empty result. A second LLM automatically generates the NL question and decomposition for an accepted variant, **automatically expanding the exemplar bank without additional annotation**.

## Progression
- **prev** [EHRSQL: A Practical Text-to-SQL Benchmark for Electronic Health Records](230116_EHRSQL_Practical_Text_to_SQL_Electronic_Health_Records.md) · 230116
- **prev** [CLINSQL: Patient-Similarity Cohort Reasoning in Clinical Text-to-SQL](260114_CLINSQL_Patient_Similarity_Cohort_Reasoning.md) · 260114
- **prev** [CLUES: Disentangling Ambiguity from Instability in Clinical Text-to-SQL](260212_CLUES_Disentangling_Ambiguity_From_Instability.md) · 260212
- **prev** [CBR-to-SQL: Rethinking Retrieval-based Text-to-SQL using Case-based Reasoning in the Healthcare Domain](260305_CBR_to_SQL_Case_Based_Reasoning_Healthcare_Text_to_SQL.md) · 260305
- **peer** [You Can't Trust an AI Agent You Can't Debug](../agent_evaluation/260629_Blog_You_Cant_Trust_An_AI_Agent_You_Cant_Debug.md) · 260629

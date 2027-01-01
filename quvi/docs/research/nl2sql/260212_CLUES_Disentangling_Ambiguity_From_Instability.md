# CLUES: Disentangling Ambiguity from Instability in Clinical Text-to-SQL

**Source** arXiv · 2026-02-12 · [original](https://arxiv.org/abs/2602.12015) · Angelo Ziletti, Leonardo D'Ambrosi
**Difficulty** L3 · **Verdict** CORE
- **Full title**: "Disentangling Ambiguity from Instability in Large Language Models: **A Clinical Text-to-SQL Case Study**" (CLUES is the framework name, not the title prefix)

## Abstract

When deploying LLM-based clinical Text-to-SQL, one must distinguish the cause of output diversity into **input ambiguity** — cases requiring a clarification request — and **model instability** — cases requiring human review. **[LatentRefusal(260115)](260115_LatentRefusal_Latent_Signal_Refusal_For_Unanswerable_Queries.md) proposed an approach that binary-predicts answerability based on hidden activations, but did not decompose the source of uncertainty into ambiguity and instability.** CLUES is a framework that decomposes semantic uncertainty into an **ambiguity score** and an **instability score**, computing instability as the **Schur complement** of a bipartite semantic graph matrix. It achieves improvements over existing uncertainty methods (Kernel Language Entropy, etc.) on multiple benchmarks, and the high-ambiguity/high-instability regime **captures 51% of errors while covering only 25%** of all queries, supporting efficient error triage.

## Progression
- **prev** [EHRSQL: A Practical Text-to-SQL Benchmark for Electronic Health Records](230116_EHRSQL_Practical_Text_to_SQL_Electronic_Health_Records.md) · 230116
- **prev** [LatentRefusal: Latent-Signal Refusal for Unanswerable Text-to-SQL Queries](260115_LatentRefusal_Latent_Signal_Refusal_For_Unanswerable_Queries.md) · 260115
- **next** [FD-NL2SQL: Feedback-Driven Clinical NL2SQL that Improves with Use](260417_FD_NL2SQL_Feedback_Driven_Clinical_NL2SQL_Improves_With_Use.md) · 260417
- **rival** [Two Surfaces of Ambiguity: Complementary Ambiguity Detection for Text-to-SQL](260831_Paper_Two_Surfaces_Of_Ambiguity_Complementary_Detection_For_Text_To_SQL.md) · 260831 — sampling diversity as a decomposed scalar score (Schur complement) vs. as a generator of askable clarification questions
- **peer** [TACO: A Benchmark for Open-Domain Text-to-SQL with Ambiguous and Cross-Database Queries](260612_Paper_TACO_Benchmark_Open_Domain_Text_To_SQL_Ambiguous_Cross_Database_Queries.md) · 260612

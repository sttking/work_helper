# CBR-to-SQL: Rethinking Retrieval-based Text-to-SQL using Case-based Reasoning in the Healthcare Domain

**Source** arXiv · 2026-03-05 · [original](https://arxiv.org/abs/2603.05569) · Hung Nguyen, Hans Moen, Pekka Marttinen (**Department of Computer Science, Aalto University**)
**Difficulty** L2 · **Verdict** CORE

## Abstract

To overcome the limitations of existing RAG in natural-language-to-SQL conversion over medical EHR databases, this paper proposes the CBR-to-SQL framework based on Case-Based Reasoning (CBR) principles. It converts question-SQL pairs into reusable abstract case templates via entity masking and applies a two-stage retrieval (logical structure → entity resolution) mechanism. On the MIMICSQL dataset it achieves SOTA logical form accuracy (0.828), and in the data-scarce setting (IDB) the performance gap over RAG widens 2× — demonstrating its sample-efficiency advantage.

## Progression
- **prev** [CLINSQL: Patient-Similarity Cohort Reasoning in Clinical Text-to-SQL](260114_CLINSQL_Patient_Similarity_Cohort_Reasoning.md) · 260114
- **next** [FD-NL2SQL: Feedback-Driven Clinical NL2SQL that Improves with Use](260417_FD_NL2SQL_Feedback_Driven_Clinical_NL2SQL_Improves_With_Use.md) · 260417
- **next** [Value-grounded schema-graph reasoning for auditable Text-to-SQL in electronic medical records](261127_Paper_Value_Grounded_Schema_Graph_Reasoning_For_Auditable_Text_To_SQL_In_Electronic_Medical_Records.md) · 261127 — same MIMICSQL test set: CBR-to-SQL reports 0.828 logical-form accuracy, VGSG-CoT 0.943 / 0.956 execution accuracy with 1.5B / 7B students (different metrics)

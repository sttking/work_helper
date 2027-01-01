# Verifying Text-to-SQL Queries under Changing Business Semantics

**Source** arXiv preprint · 2026-10-30 · [original](https://arxiv.org/abs/2610.41090) · Genliang Zhu, Xiaobo Chen, Ziyuan Wang, Chu Wang (Accentrust; Georgia Tech; UMass Amherst; Duke; UIUC)
**Difficulty** L3 · **Verdict** KEEP

## Abstract

Successful SQL execution does not establish semantic correctness when business definitions change. The paper studies revalidation of fixed queries after changes to refund attribution, tax treatment, eligible populations and exchange-rate dates. An executable verification profile binds the requested revision and knowledge cutoff to legal counterexample data and exact monetary comparison. A preregistered confirmation on 32 newly authored revision families and two local producer bundles retains 192 query-definition cells: 144 nonconforming, 36 finite-suite agreeing and 12 unresolved; 63 of the nonconforming cells agree on the current snapshot. At an eight-ledger budget, obligation-guided checking detects 137 discrepancies versus 127 for generic ordering (+6.9 points, family bootstrap 95% interval [2.1, 13.6]), and no ledger arm rejects any of the 36 agreeing cells. Current-obligation and equal-weight scoring match the guided result, so the benefit comes from coverage rather than revision-specific priority. A legal discrepancy refutes conformance, while agreement holds only for the recorded suite; the result is scoped to the authored schema and local models.

## Progression
- **prev** [Semantic Evaluation for Text-to-SQL with Distilled Test Suites](201006_Test_Suite_Semantic_Evaluation_Text_to_SQL.md) · 201006 — builds on distilled test-suite counterexample databases, re-aimed from SQL-vs-gold equivalence to conformance with an approved business definition
- **prev** [SpotIt+: Verification-based Text-to-SQL Evaluation with Database Constraints](260304_SpotIt_Plus_Verification_Based_Text_to_SQL_Evaluation.md) · 260304 — SpotIt+ finds distinguishing instances under database constraints; this paper keeps the constraint-aware search but takes the business revision as the reference
- **see also** [EvoSchema: Towards Text-to-SQL Robustness Against Schema Evolution](260311_EvoSchema_Text_to_SQL_Robustness_Against_Schema_Evolution.md) · 260311 · [When the Semantic Layer Is Wrong: Do LLM Data Agents Follow or Flag Faulty Business Definitions?](261104_Paper_When_The_Semantic_Layer_Is_Wrong_Do_LLM_Data_Agents_Follow_Or_Flag_Faulty_Business_Definitions.md) · 261104

# Format-Constraint Coupling in Knowledge Graph Construction from Statistical Tables

**Source** arXiv preprint · 2026-05-21 · [original](https://arxiv.org/abs/2605.21974) · Jingxuan Qi, Zhiqiang Ye, Yuxiang Feng (corresponding, **SCUT** — `yxfeng@scut.edu.cn`)
**Difficulty** L3 · **Verdict** CORE

## Abstract
An extraction schema should not reduce knowledge-graph fidelity. But on statistical CSVs, it can. Targeting the country-by-year time-series matrix — a layout common on open-data portals — this paper shows that **serialization format and schema constraint interact super-additively**. Their combined effect exceeds the sum of the independent effects by up to **+1.180** (2×2 factorial, 6 datasets). The bootstrap 95% CI is strictly positive on 4 of 6 datasets, and the evidence is strongest for wide Type-II matrices. More critically, a schema mismatched to the format induces a **catastrophic mismatch** — fact coverage drops below the unconstrained baseline on 4 of 6 datasets, via entity inflation or extraction refusal. The authors name this observed pattern **format-constraint coupling**. Probing and token ablation support a surface-form anchoring explanation centered on column-name reference. Controlled variants across format-schema pairing, GraphRAG host, and LLM family show the same direction within the measurement range, with only one LLM family showing partial activation. There is also a diagnostic implication: the three standard retrieval modes largely mask construction quality (delta ≤ 1pp), but **direct graph access reveals the gap by up to +47.6pp (p < 0.0001)**. For fidelity-aware evaluation, they release **CSVFidelity-Bench** — 15 datasets, 11 Type-II matrices, 4 Type-III tables, 1,892 Gold Standard facts across 6 domains.

## Progression
- **prev** [DIAL-KG: Schema-Free Incremental Knowledge Graph Construction via Dynamic Schema Induction and Evolution-Intent Assessment](260320_DIAL_KG_Schema_Free_Incremental_Knowledge_Graph_Construction.md) · 260320
- **prev** [OntoKG: Ontology-Oriented Knowledge Graph Construction with Intrinsic-Relational Routing](260403_OntoKG_Ontology_Oriented_KG_Construction_Intrinsic_Relational_Routing.md) · 260403

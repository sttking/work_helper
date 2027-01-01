# Containment of Aggregate Queries

**Source** SIGMOD Record 34(1), Database Principles Column · 2005-03-01 · [original](https://sigmodrecord.org/publications/sigmodRecord/0503/p77.column.libkin.pdf) · Sara Cohen (Faculty of Industrial Engineering and Management, Technion)
**Difficulty** L4 · **Verdict** CORE

## Abstract

A survey column on why deciding containment and equivalence of *aggregate* queries is a different problem from the non-aggregate case, and what is known about it. The motivating result is negative: equivalence of positive non-aggregate queries is characterized by **homomorphisms**, and that characterization does not carry over — a homomorphism exists in both directions between two bodies that nonetheless return different `count` values, because a tuple's *number* of derivations is invisible to a homomorphism but decides an aggregate. The column's central positive result is the class of **expandable** aggregation functions: α is expandable if `α(B⊗N) = α(B'⊗N)` iff `α(B) = α(B')` for all bags and all positive integers N — informally, scaling every multiplicity by the same factor does not change whether two bags agree. **`max`, `cntd` (count-distinct), `count`, `sum` and `avg` are expandable**, and for any expandable α, **containment reduces to equivalence**: `q ⊆ q'` iff `(q⊗q) ≡ (q'⊗q)` (Theorem 6.4). Complexity of equivalence is tabulated by function: on positive relational queries `max`/`percent`/`avg` are NP-complete and `count`/`sum` are GI-complete; adding comparisons puts `max` at Π₂ᴾ-complete and `count`/`sum`/`percent`/`avg` in PSPACE.

## Progression
- **prev** [Algorithms for Rewriting Aggregate Queries Using Views](000501_Paper_Algorithms_For_Rewriting_Aggregate_Queries_Using_Views.md) · 000501 — the algorithms paper lacked a complete equivalence theory; this column states the characterizations that reduce containment to equivalence
- **peer** [A Cube Algebra with Comparative Operations: Containment, Overlap, Distance and Usability](220317_Paper_A_Cube_Algebra_With_Comparative_Operations_Containment_Overlap_Distance_And_Usability.md) · 220317 — grain derivability decided on query syntax, where this decides it on bag semantics
- **peer** [PIVOT and UNPIVOT: Optimization and Execution Strategies in an RDBMS](040831_Paper_Pivot_And_Unpivot_Optimization_And_Execution_Strategies_In_An_RDBMS.md) · 040831 — the same question asked of the aggregate function rather than the query: expandability decides containment here, NULL-invariance decides whether a pivot may be rewritten as a group-by there

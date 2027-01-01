# Algorithms for Rewriting Aggregate Queries Using Views

**Source** ADBIS-DASFAA 2000 · 2000-05-01 · [original](https://lirias.kuleuven.be/retrieve/2b186a84-0300-466c-857f-8ece8153ed7a) · Sara Cohen (Hebrew University of Jerusalem), Werner Nutt (DFKI), Alexander Serebrenik (K.U. Leuven)
**Difficulty** L4 · **Verdict** CORE
**Source access** Read the K.U. Leuven technical report version (Report CW, May 2000), not the LNCS proceedings version; the date above is the technical report's.

## Abstract

Aggregation reduces the granularity of data, and reusing the answer to a previously materialized aggregate query is the main way to make a new one cheap — which is the problem of **rewriting aggregate queries using views**. The paper's premise is that the existing algorithms for this were ad-hoc: **sound, but never proven complete**, because there was no theory of when two aggregate queries are equivalent. The authors' earlier syntactic characterizations of aggregate-query equivalence decide *when a rewriting exists*, but those decision procedures do not lend themselves to implementation. This paper closes that gap with **practical algorithms for rewriting queries with `count` and `sum`** — sound, and complete for important cases — and shows the techniques improve known procedures for rewriting non-aggregate queries, which can then be adapted to obtain algorithms for **`min` and `max`**. A rewriting is possible only if the query is *derivable* from the views: the formal statement of "can this result be computed from one held at a different grain."

## Progression
- **next** [Containment of Aggregate Queries](050301_Paper_Containment_Of_Aggregate_Queries.md) · 050301 — the equivalence theory these algorithms lacked, stated as expandable aggregation functions
- **peer** [A Cube Algebra with Comparative Operations: Containment, Overlap, Distance and Usability](220317_Paper_A_Cube_Algebra_With_Comparative_Operations_Containment_Overlap_Distance_And_Usability.md) · 220317 — the same derivability question posed over OLAP cube queries rather than logical views
- **see also** [Index and Materialized View Selection in Data Warehouses](../dba_agent/170127_Paper_Index_And_Materialized_View_Selection_In_Data_Warehouses.md) · 170127 — view selection decides which views to materialize; rewriting decides whether a query is derivable from them
- **peer** [PIVOT and UNPIVOT: Optimization and Execution Strategies in an RDBMS](040831_Paper_Pivot_And_Unpivot_Optimization_And_Execution_Strategies_In_An_RDBMS.md) · 040831 — aggregate rewriting on the other axis — derivability moves a result across grain, the pivot identity moves it across the row/column roles

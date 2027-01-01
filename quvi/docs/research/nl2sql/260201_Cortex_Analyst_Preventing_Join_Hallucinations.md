# Snowflake Cortex Analyst: Preventing Join Hallucinations and Double Counting

**Source** Snowflake · 2026-02-01 · [original](https://www.snowflake.com/en/engineering-blog/snowflake-cortex-analyst-introducting-joins-complex-schemas/) · 🔴 **Yahia Bsat** (Snowflake)
**Difficulty** L2 · **Verdict** CORE

## Summary

- Cortex Analyst stops join hallucination and double counting not by constraining generation but by validating the produced SQL against a directed granularity graph, correcting on failure.
- Granularity, not the table, is the unit: nodes merge one-to-one tables, edges are many-to-one joins, and a query's own level is computable from its `GROUP BY` / `SELECT DISTINCT` columns.
- The hard case is CTE-to-CTE joins with no declared relationship, solved by growing the graph one CTE at a time — and it is the half QUVI inherits first, since its join hints carry no cardinality.

## Progression
Where [「Bloomberg PEXA Framework」](251201_Bloomberg_PEXA_Framework.md) builds a multi-stage verification framework on top of the semantic layer, this post presents concrete techniques for blocking JOIN hallucinations such as Fan Trap/Chasm Trap at the source via the semantic model's explicit relationship definitions, and extends the scope of coverage to enterprise complexity through Multifact schema support.

- **prev** [Snowflake Cortex Analyst: Evaluating Text-to-SQL Accuracy for Real-World BI](241201_Cortex_Analyst_Text2SQL_Accuracy_BI.md) · 241201
- **prev** [Optimizing AlloyDB AI Text-to-SQL Accuracy](251219_Google_AlloyDB_Text2SQL_Accuracy.md) · 251219
- **prev** [Bloomberg PEXA Framework](251201_Bloomberg_PEXA_Framework.md) · 251201
- **next** [Mind the Trap As LLMs Guess the Data Model: Grain-Aware Guards Against Fan-out in Text-to-SQL and Its Benchmarks](261121_Paper_Mind_The_Trap_As_LLMs_Guess_The_Data_Model_Grain_Aware_Guards_Against_Fan_Out_In_Text_To_SQL_And_Its_Benchmarks.md) · 261121 — Cortex Analyst asserted that declaring relationship types prevents bad joins; this measures which declared evidence actually cuts fan-out (grain-aware FDs yes, plain FDs and column statistics no)
- **next** [Beyond the semantic model: composable metrics for AI agents](261203_Blog_Beyond_The_Semantic_Model_Composable_Metrics_For_AI_Agents.md) · 261203 — Cortex Analyst blocks fan/chasm traps by validating generated SQL against declared relationships; this moves the guarantee into the engine, where MEASURE() keeps source-row identity whatever SQL the agent writes
- **peer** [Introducing Cortex Sense: Grounded Context for the Data You Never Modeled](260630_Blog_Introducing_Cortex_Sense_Grounded_Context_Data_You_Never_Modeled.md) · 260630

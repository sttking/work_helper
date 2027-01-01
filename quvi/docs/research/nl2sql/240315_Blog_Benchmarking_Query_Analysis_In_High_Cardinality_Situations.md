# Benchmarking Query Analysis in High Cardinality Situations

**Source** LangChain · 2024-03-15 · [original](https://www.langchain.com/blog/high-cardinality) · The LangChain Team (LangChain)
**Difficulty** L2 · **Verdict** KEEP

## Summary
- Correcting a high-cardinality categorical value **after** generation beats retrieving valid values before it — 83% vs 65% accuracy on a 10k-name benchmark.
- Stuffing all 10,000 legal values into the prompt is the worst option on every axis at once: **26% accuracy, ~5 s, $8.44**.
- Character-trigram TF-IDF beats embeddings **before** the LLM call (65% vs 57%) and loses to them **after** it (74% vs 83%) — the right retriever depends on the stage.

## Progression
This attaches to the value-linking thread. [「ValueNet: A Natural Language-to-SQL System that Learns from Database Information」](200601_ValueNet_Natural_Language_to_SQL_Database_Information.md) established value handling as a distinct sub-problem; [「CHESS: Contextual Harnessing for Efficient SQL Synthesis」](240527_CHESS_Contextual_Harnessing_Efficient_SQL_Synthesis.md) added LSH-based entity retrieval over database values; [「DIVER: Robust Text-to-SQL with Dynamic Value Linking」](260212_DIVER_Robust_Text_to_SQL_With_Dynamic_Value_Linking.md) made the linking dynamic and interactive. All three retrieve valid values **before** generation.

The claim-level delta is a **stance reversal with data behind it**: correct after generation rather than retrieve before it, on the argument that the model writes a *better query for the retriever* than the user's raw phrasing does. It also supplies the first latency and cost figures per option, an axis the value-linking papers never quantify. Saturation on the pre-generation side is dense; this is the collection's only entry on the post-generation snap stage. An incremental engineering-side delta measured on a 2024 synthetic benchmark caps it at **KEEP**.

- **prev** [ValueNet: A Natural Language-to-SQL System that Learns from Database Information](200601_ValueNet_Natural_Language_to_SQL_Database_Information.md) · 200601 — established value handling as a distinct sub-problem this benchmark re-stages
- **rival** [DIVER: Robust Text-to-SQL with Dynamic Interactive Value Linking and Evidence Reasoning](260212_DIVER_Robust_Text_to_SQL_With_Dynamic_Value_Linking.md) · 260212 — dynamic value linking before generation vs snapping the generated literal afterwards; this measures the reversal
- **rival** [CHESS: Contextual Harnessing for Efficient SQL Synthesis](240527_CHESS_Contextual_Harnessing_Efficient_SQL_Synthesis.md) · 240527 — LSH entity retrieval feeding the prompt vs post-generation correction, with cost and latency priced

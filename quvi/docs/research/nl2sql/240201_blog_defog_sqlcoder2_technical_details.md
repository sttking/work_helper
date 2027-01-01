# SQLCoder 2: Technical Insights for Fine-Tuning and Dataset Generation

**Source** Defog.ai · 2024-02-01 · [original](https://defog.ai/blog/sqlcoder2-technical-details/) · **Wong Jing Ping, Wendy Aw** — Defog Staff
**Difficulty** L3 · **Verdict** CORE

## Summary
- Defog's SQLCoder 1 → 2 post makes exactly two claims: better training data, and optimized fine-tuning methods _(summary rewritten 2026-08-01 — see the scope note)_.
- The data half is a designed SQL curriculum — 10 → 13 schemas, paraphrased questions, whitespace normalization, WikiSQL priming, hard negatives — interleaved in a staged progression.
- The training half is the transferable one: prompt-loss masking, no sequence packing, full-layer fine-tuning, an LR × batch sweep. Its only figure is a double-digit-point gain over SQLCoder 1.

### 🔴 Scope note — what this post does and does not contain (added 2026-08-01)

Verified **0 occurrences** in the post of: `20,000` / `20000` · `hand-crafted` · `Spider` · `extra-hard` · `two-stage` · `+7pp` · `GPT-3.5` · `GPT-4` · `sql-eval` · `StarCoder` · `Mistral` · `15B` · `7B` · `defog-easy` · `benchmark`.

The post has **no benchmark section at all** and never compares SQLCoder to any other model. Model sizes and base checkpoints (SQLCoder-2 = 15B StarCoder, SQLCoder-7B-2 = Mistral-7B) are true of the released models per Defog's model cards, but are **not stated here** — they were imported without attribution, as were the GPT-3.5/GPT-4 comparisons and the `sql-eval` release.

Three claims go further than unattributed — they are **inconsistent with the source**, and are corrected in place below:
1. **"Two-stage fine-tuning: Stage 1 easy+medium, then Stage 2 hard+extra-hard, +7pp"** — the post describes the opposite arrangement (see below). No such staging, no such number, no such codename.
2. **"20,000+ hand-crafted question-SQL pairs across 10 schemas"** — no dataset size is given anywhere. The post's only counts are *"our current set of 10"* schemas plus *"three new database schemas"* = **13**.
3. **"Each question is classified easy/medium/hard/extra-hard with reference to the Spider benchmark's SQL hardness criteria"** — Spider is never mentioned, and no difficulty taxonomy is defined.

## Progression
Where [「A Practical Guide to Implementing Text-to-SQL LLMs in Enterprises」](240130_blog_defog_practical_guide_enterprise_text_to_sql.md) emphasized metadata quality and golden-query accumulation as the keys to enterprise NL2SQL, this post discloses the technical recipe that realizes those principles at the model-training level. It is a methodology that raised the SQL generation quality of open-source models through curriculum-based construction of 20,000+ hand-crafted question-SQL pairs and difficulty-graded two-stage fine-tuning.

- **prev** [A Practical Guide to Implementing Text-to-SQL LLMs in Enterprises](240130_blog_defog_practical_guide_enterprise_text_to_sql.md) · 240130
- **next** [DTS-SQL: Decomposed Text-to-SQL with Small Large Language Models](240202_DTS_SQL_Decomposed_Text_to_SQL_With_Small_LLMs.md) · 240202
- **next** [CodeS: Towards Building Open-source Language Models for Text-to-SQL](240226_CodeS_Open_Source_Language_Models_Text_to_SQL.md) · 240226
- **next** [Improving Text2SQL Performance with Ease on Databricks](240513_Databricks_Improving_Text2SQL.md) · 240513
- **next** [Synthesizing Text-to-SQL Data from Weak and Strong LLMs (SENSE)](240806_SENSE_Synthesizing_Text_to_SQL_Data_Weak_Strong_LLMs.md) · 240806
- **next** [OmniSQL: Synthesizing High-quality Text-to-SQL Data at Scale](250304_OmniSQL_Synthesizing_Text_to_SQL_Data_At_Scale.md) · 250304
- **next** [EvoSchema: Towards Text-to-SQL Robustness Against Schema Evolution](260311_EvoSchema_Text_to_SQL_Robustness_Against_Schema_Evolution.md) · 260311

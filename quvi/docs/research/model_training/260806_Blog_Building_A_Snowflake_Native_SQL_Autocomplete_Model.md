# Building a Snowflake-Native SQL Autocomplete Model

**Source** Snowflake · 2026-08-06 · [original](https://www.snowflake.com/en/engineering-blog/specializing-small-model-sql-autocomplete/) · Arun Ponnusamy, Anni Li, Paul Dong, Hamid Mousavi, Kelvin So, Khalid Bijon, Yite Wang, Yueqin Yin, Jaeseong Lee, Yuxiong He, Zhewei Yao (Snowflake)
**Difficulty** L3 · **Verdict** CORE

## Summary

- A **4B dense** model replaced a **30B-A3B MoE** for SQL autocomplete in Snowsight, trained SFT + GRPO on reconstructed internal editing sessions.
- Dropping training targets whose identifiers and literals the context cannot predict bought **+13.5 pp precision** (23.9% → 37.4%) — the largest single lever reported.
- Production A/B at ~2M daily triggers / 70k users: precision **23.4% → 40.4%**, acceptance **17.80% → 26.35%**, median latency **−71%**.

## Progression
This extends **MT(paper)-10** (RLAIF / LLM-as-judge reward revival) while bridging into **MT(paper)-13** (domain last-mile / tool-internalization SLM) and the Snowflake nl2sql production line. Nearest priors are [「1.7B > 235B: Training a David to Outperform a Goliath with Reinforcement Learning」](260417_blog_snowflake_1_7B_outperform_235B_RLAIF_GRPO.md) — same organization, same GRPO-plus-judge recipe, so this is the *n*th installment but not a repackaging — [「Achieving Human-Level Document Extraction with AI_EXTRACT Fine-Tuning」](260529_blog_snowflake_arctic_extract_fine_tuning_human_level_extraction.md), and 「Function-Aware Fill-in-the-Middle as Mid-Training for Coding Agent Foundation Models」, the only other fill-in-the-middle occupant — and a mid-training objective rather than a served autocomplete product.

The claim-level delta is three-fold: **target-side context grounding** as the dominant data lever, head-to-head evidence that an **LLM judge beats a rule-based SQL-BLEU reward**, and an **abstention-calibrated** evaluation triad — all on unoccupied ground (cursor-position SQL completion, where 260417 was clinical-note generation), so the bridge / first-occupant exemption applies against the dense-line demotion. Census: `MT(paper)-10 DENSE n=22 +8/60d` (last 2026-08-26, the line it extends), `MT(paper)-13 DENSE n=20 +10/60d` (last 2026-08-20).

- **peer** [1.7B > 235B: Training a David to Outperform a Goliath with Reinforcement Learning](260417_blog_snowflake_1_7B_outperform_235B_RLAIF_GRPO.md) · 260417 · [Achieving Human-Level Document Extraction with AI_EXTRACT Fine-Tuning](260529_blog_snowflake_arctic_extract_fine_tuning_human_level_extraction.md) · 260529

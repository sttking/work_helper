# Achieving Human-Level Document Extraction with AI_EXTRACT Fine-Tuning

**Source** Snowflake · 2026-05-29 · [original](https://www.snowflake.com/en/engineering-blog/arctic-extract-fine-tuning/) · Mateusz Chilinski, Jerzy Toeplitz, Piotr Storozenko, Neeraj Jain — Snowflake
**Difficulty** L2 · **Verdict** CORE

## Summary

- Snowflake claims human-level extraction from LoRA-tuning its vision LLM Arctic-Extract, but the honest margin is +4.3 ANLS\* over an untuned Claude Sonnet 4.6, not the +39.5 best-dataset figure.
- The operationally interesting result is calibration, not accuracy: the confidence gap between correct and incorrect predictions widens enough to make threshold-based human-in-the-loop routing viable.
- Data efficiency is the practical hook — useful gains from roughly 20 labeled documents, strongest above 150 — on a vendor self-report over undisclosed internal datasets.

## Progression
This post sits atop the parameter-efficient fine-tuning progression within model_training — 「Everything you need to know about Fine-tuning and Merging LLMs — Maxime Labonne」 (a consolidated overview of SFT/LoRA/QLoRA · merging) and [「Internalizing Tool Knowledge in Small Language Models via QLoRA Fine-Tuning」](260518_Internalizing_Tool_Knowledge_Small_Language_Models_QLoRA.md) (internalizing domain knowledge into an SLM via QLoRA). Where the earlier pieces covered the *methodology* and *knowledge internalization* of LoRA/QLoRA, this post advances the line as a vendor case that applies those techniques to a **production vision-LLM product (AI_EXTRACT)** and shows, with data, (a) the actual quality curve up to human-level, (b) the data-efficiency curve of gains versus number of labeled documents, and (c) that fine-tuning improves not only accuracy but also **confidence calibration**, enabling human-in-the-loop routing.

- **see also** [The Power of RLVR: Training a Leading SQL Reasoning Model](../nl2sql/250901_Databricks_RLVR_SQL_Reasoning_Model.md) · 250901

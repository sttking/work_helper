# Knowledge Distillation for Low-Resource Open-source Text-to-SQL Model

**Source** arXiv preprint · 2026-05-13 · [original](https://arxiv.org/abs/2605.22843) · Tianhao Qiu, Xiaojun Chen (Shenzhen University)
**Difficulty** L3 · **Verdict** CORE
> **Provenance.** This document was written from the abstract and said so ("Absolute EX/EM numbers per individual benchmark are per the original body — at the abstract level…"). The full text was available at `arxiv.org/html/2605.22843v1`. What abstract-only reading cost here was not detail but **the entire second half of the method**: the paper has two training/inference arms, **KE-ICL** and **KE-RL** (reinforcement learning), and this document described only the first.

## Abstract

Text-to-SQL converts natural-language questions into executable SQL so that non-expert users can access relational DBs. In the real world, performance is constrained in low-resource settings where high-quality `<question, SQL>` annotations are scarce, especially on domain-specific DBs. Additional difficulties are opaque schema definitions, abbreviations, and implicit business logic not stated in the schema. Existing data-synthesis and prompting techniques increase coverage but fail to generate task-specific, semantically grounded examples aligned with DB constraints. To address this, this paper proposes a knowledge-aware Text-to-SQL framework that builds a **task-specific knowledge base** containing schema semantics, abbreviations, business logic, and query patterns, and injects it into both training and inference. The framework generates diverse, context-grounded synthetic training data and strengthens inference with targeted knowledge retrieval. In experiments on 7 benchmarks spanning general and domain-specific, it substantially improves the Text-to-SQL performance of both open-source and closed-source LLMs, especially in low-resource domain-specific settings.

## Progression
- **prev** [DataGpt-SQL-7B: An Open-Source Language Model for Text-to-SQL](240924_DataGpt_SQL_7B_Open_Source_Language_Model_Text_to_SQL.md) · 240924
- **prev** [MSc-SQL: Multi-Sample Critiquing Small Language Models For Text-To-SQL Translation](241016_MSc_SQL_Multi_Sample_Critiquing_Small_Language_Models_Text_to_SQL.md) · 241016
- **prev** [Knowledge Distillation with Structured Chain-of-Thought for Text-to-SQL (Struct-SQL)](251218_Struct_SQL_Knowledge_Distillation_Structured_CoT_Text_to_SQL.md) · 251218

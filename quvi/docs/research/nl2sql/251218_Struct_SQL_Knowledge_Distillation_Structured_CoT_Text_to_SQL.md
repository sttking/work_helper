# Knowledge Distillation with Structured Chain-of-Thought for Text-to-SQL

**Source** arXiv · 2025-12-18 · [original](https://arxiv.org/abs/2512.17053) · Khushboo Thaker, Yony Bresler (Crater Labs, Toronto, Canada)
**Difficulty** L2 · **Verdict** CORE

## Abstract

To address the triple dilemma of cost, security, and performance in enterprise Text-to-SQL deployment, this paper proposes **Struct-SQL**. When distilling the reasoning ability of a large LLM into an SLM, it uses **Query Plan CoT (QP-CoT)** — a structured reasoning representation that uses the query execution plan as a formal blueprint — as the supervision signal instead of unstructured Chain-of-Thought (CoT). Distilling from GPT-4o (teacher) to Qwen3-4B (student) achieved a **+8.1pp** absolute improvement over the unstructured-CoT distillation baseline, and a detailed error analysis confirmed a marked reduction in syntactic errors as the key driver.

## Progression
- **prev** [RetrySQL: text-to-SQL training with retry data for self-correcting query generation](250703_RetrySQL_Text_to_SQL_Training_With_Retry_Data.md) · 250703
- **next** [Integrating Reasoning and Generalization in Text-to-SQL via Self-Enhanced Fine-Tuning](260614_Paper_Integrating_Reasoning_And_Generalization_In_Text_To_SQL_Via_Self_Enhanced_Fine_Tuning.md) · 260614 — Shares structured CoT; the trace source moves from teacher distillation to self-bootstrapping
- **next** [LeGo-Code: Can Modular Curriculum Learning Advance Complex Code Generation? Insights from Text-to-SQL](260420_LeGo_Code_Modular_Curriculum_Learning_Text_to_SQL.md) · 260420
- **next** [Knowledge Distillation for Low-Resource Open-source Text-to-SQL Model](260513_Knowledge_Distillation_LowResource_OpenSource_TextToSQL_Model.md) · 260513

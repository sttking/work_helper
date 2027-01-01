# ORANGE: An Online Reflection and Generation Framework with Domain Knowledge for Text-to-SQL

**Source** arXiv · 2025-11-02 · [original](https://arxiv.org/abs/2511.00985) · Yiwen Jiao*, Tonghui Ren*, Yuche Gao*, Zhenying He, Yinan Jing, Kai Zhang, X. Sean Wang — **Fudan University**; **Tencent Cloud**; **University of Cambridge** _(the "Rayeeren Ren" byline recorded previously does not appear in the paper's author list)_
**Difficulty** L3 · **Verdict** CORE

## Abstract

The gap between an LLM's general knowledge and domain-specific DB semantics limits Text-to-SQL accuracy.
**Where [MAGIC(240618)](240618_MAGIC_Generating_Self_Correction_Guideline_For_In_Context_Text_to_SQL.md) generated self-correction guidelines offline from training-set failures, ORANGE extends this to a self-evolutionary framework that accumulates and reflects domain knowledge online from SQL translation logs during operation, so accuracy improves the more it is used.**
**ORANGE** is a self-evolutionary framework that **builds a domain-specific knowledge base online** from SQL translation logs, and minimizes knowledge-generation errors via **nested Chain-of-Thought + tuple-semantic tracking**. The accumulated domain knowledge is used as in-context examples for subsequent queries, and accuracy improves the more it is used. **65.12%** on BIRD (GPT-4o-mini based), and **+5.63%** improvement on the domain-specific Science benchmark.

## Progression

This paper is the *online reflection* stage of the **NL-Self-Correction** progression — extending from single-call self-correction to *domain knowledge accumulated across sessions*. Same-line peers:
- [Self-Debugging (230405)](230405_Self_Debugging_Teaching_LLMs_To_Self_Debug.md) — origin
- [MAGIC (240618)](240618_MAGIC_Generating_Self_Correction_Guideline_For_In_Context_Text_to_SQL.md) — guideline-based ICL
- [Reflective Reasoning (260110)](260110_Reflective_Reasoning_SQL_Generation.md) — making reflection explicit in the reasoning trace

- **prev** [Teaching Large Language Models to Self-Debug](230405_Self_Debugging_Teaching_LLMs_To_Self_Debug.md) · 230411
- **prev** [RubikSQL: Lifelong Learning Agentic KB as an Industrial NL2SQL System](250825_RubikSQL_Lifelong_Learning_Agentic_KB_For_Industrial_NL2SQL.md) · 250825
- **prev** [MAGIC: Generating Self-Correction Guideline for In-Context Text-to-SQL](240618_MAGIC_Generating_Self_Correction_Guideline_For_In_Context_Text_to_SQL.md) · 240618
- **next** [Reflective Reasoning for SQL Generation](260110_Reflective_Reasoning_SQL_Generation.md) · 260110
- **next** [Arming Data Agents with Tribal Knowledge](260213_Arming_Data_Agents_With_Tribal_Knowledge.md) · 260213
- **next** [Companion Agents: A Table-Information Mining Paradigm for Text-to-SQL](251217_Companion_Agents_Table_Information_Mining.md) · 251217
- **next** [DIVER: Robust Text-to-SQL with Dynamic Interactive Value Linking and Evidence Reasoning](260212_DIVER_Robust_Text_to_SQL_With_Dynamic_Value_Linking.md) · 260212 — DIVER diff-table names ORANGE (2511 review)
- **next** [From Test-Time Scaling to Reusable Memory: Measuring Crystallization in Text-to-SQL](260807_Paper_From_Test_Time_Scaling_To_Reusable_Memory_Measuring_Crystallization_In_Text_To_SQL.md) · 260807 — NL-3 experience-reuse origin; this isolates held-out same-database transfer from replay
- **peer** [TAHOE: Text-to-SQL with Automated Hint Optimization from Experience](260610_Paper_TAHOE_Text_To_SQL_With_Automated_Hint_Optimization_From_Experience.md) · 260610

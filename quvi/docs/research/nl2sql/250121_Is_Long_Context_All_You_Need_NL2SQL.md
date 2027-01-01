# Is Long Context All You Need? Leveraging LLM's Extended Context for NL2SQL

**Source** arXiv · 2025-01-21 · [original](https://arxiv.org/abs/2501.12372) · Yeounoh Chung, Gaurav T. Kakkar, Yu Gan, Brenton Milne, Fatma Özcan (all **Google**)
**Difficulty** L2 · **Verdict** CORE

## Abstract

A systematic study of how LLMs with extended context windows improve NL2SQL performance. **Where [Distillery (240814)](240814_Distillery_Death_of_Schema_Linking.md) argued qualitatively that schema linking can be dropped outright once the schema fits the context window, this paper converts that premise into a measurement — the question is no longer *whether* to filter but *which context types earn their tokens*, and each one is priced.** It analyzes the impact of diverse contextual information — schema, sample column values, Q&A pairs, user hints, SQL documentation, and more. Using Gemini 1.5 Pro, it achieves 67.41% on BIRD dev and 87.10% on Spider without fine-tuning or self-consistency, demonstrating that extended-context LLMs do not lose focus even amid large volumes of information. At the same time, it quantitatively measures the cost problem of ~400K tokens per request and the differential contribution of each context type.

## Progression
- **prev** [A Case Study: Text-to-SQL Failures on Enterprise Data](240313_blog_numbers_station_text_to_sql_failures_enterprise.md) · 240313
- **prev** [The Death of Schema Linking? Text-to-SQL in the Age of Well-Reasoned Language Models (Distillery)](240814_Distillery_Death_of_Schema_Linking.md) · 240814 — Distillery's qualitative "drop schema linking once the schema fits" premise turned into a per-context-type contribution + token-cost measurement (new differentiation-table row + Abstract progression sentence)
- **prev** [E-SQL: Direct Schema Linking via Question Enrichment in Text-to-SQL](240925_E_SQL_Direct_Schema_Linking_Question_Enrichment.md) · 240925 — differentiation-table baseline: E-SQL is ICL-based but context-limited; this paper applies many-shot ICL via extended context
- **prev** [CHASE-SQL: Multi-Path Reasoning and Preference Optimized Candidate Selection in Text-to-SQL](241002_CHASE_SQL_Multi_Path_Reasoning_Preference_Selection.md) · 241002 — differentiation-table comparison: CHASE-SQL uses fine-tuning + self-consistency, this paper matches fine-tuned-class accuracy with neither
- **next** [XiYan-SQL: A Novel Multi-Generator Framework for Text-to-SQL](250707_XiYan_SQL_Multi_Generator_Framework.md) · 250707
- **next** [Schema on the Inside: A Two-Phase Fine-Tuning Method for High-Efficiency Text-to-SQL at Scale](260325_Schema_On_The_Inside_Two_Phase_Fine_Tuning_Text_to_SQL.md) · 260325
- **rival** [Agentic NL2SQL to Reduce Computational Costs](251016_Agentic_NL2SQL_to_Reduce_Computational_Costs.md) · 251016 — opposite remedies to the same token-cost problem: maximal-context pole (399K tokens/request) vs agent-based 87% token reduction
- **rival** [Memo-SQL: Structured Decomposition and Experience-Driven Self-Correction for Training-Free NL2SQL](260115_Memo_SQL_Structured_Decomposition_And_Experience_Driven_Self_Correction.md) · 260115 — the two extremes of the context-budget axis: maximal context use vs 19x token reduction via decomposition + memory

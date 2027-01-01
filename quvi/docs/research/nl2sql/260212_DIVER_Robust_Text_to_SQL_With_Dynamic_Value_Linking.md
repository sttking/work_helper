# DIVER: A Robust Text-to-SQL System with Dynamic Interactive Value Linking and Evidence Reasoning

**Source** arXiv · 2026-02-12 · [original](https://arxiv.org/abs/2602.12064) · Yafeng Nan, Haifeng Sun, Zirui Zhuang, Qi Qi, Guojun Chu, Jianxin Liao, Jingyu Wang (Beijing University of Posts and Telecommunications), Dan Pei (Tsinghua University)
**Difficulty** L2 · **Verdict** CORE

## Abstract

Current Text-to-SQL models achieve high accuracy, but they **depend heavily on expert-written evidence (hints)**, and without evidence their performance drops by more than 10%. **[APEX-SQL (260211)](260211_APEX_SQL_Agentic_Exploration_For_Text_to_SQL.md) improved schema linking through active exploration based on a hypothesis-verification loop, but it did not separately address the value linking problem — matching non-semantic DB values such as abbreviations or codes.** The core bottleneck is **incomplete value linking** — conventional simple semantic-similarity matching cannot handle ambiguous questions or non-semantic DB values (abbreviations, codes, etc.). **DIVER** solves this problem without expert help through **dynamic interactive value linking** and **evidence reasoning**. A 3-agent architecture (Break up, Look up, Evidence) iteratively explores the DB within a Chain of Thoughts and Facts (CoTF) workspace and automatically generates structured evidence. It improves Execution Accuracy by up to **+10.82%** and VES by up to **+16.09%** — particularly robust on large DBs, ambiguous questions, and unstructured values.

## Progression
- **prev** [Schema-R1: A Reasoning Training Approach for Schema Linking](250613_Schema_R1_Reasoning_Training_For_Schema_Linking.md) · 250613
- **prev** [AutoLink: Autonomous Schema Exploration for Scalable Schema Linking](251121_AutoLink_Autonomous_Schema_Exploration_For_Scalable_Schema_Linking.md) · 251121
- **prev** [Dr.Spider: A Diagnostic Evaluation Benchmark towards Text-to-SQL Robustness](230121_Dr_Spider_Diagnostic_Evaluation_Text_to_SQL_Robustness.md) · 230121
- **prev** [APEX-SQL: Agentic Exploration for Text-to-SQL](260211_APEX_SQL_Agentic_Exploration_For_Text_to_SQL.md) · 260211
- **prev** [ORANGE: Online Reflection and Generation with Domain Knowledge for Text-to-SQL](251102_ORANGE_Online_Reflection_And_Generation_With_Domain_Knowledge.md) · 251102 — DIVER diff-table names ORANGE (2511 review)
- **next** [Arming Data Agents with Tribal Knowledge](260213_Arming_Data_Agents_With_Tribal_Knowledge.md) · 260213
- **rival** [Benchmarking Query Analysis in High Cardinality Situations](240315_Blog_Benchmarking_Query_Analysis_In_High_Cardinality_Situations.md) · 240315 — dynamic value linking before generation vs snapping the generated literal afterwards; this measures the reversal
- **peer** [Bootstrapping Semantic Layer from Execution for Text-to-SQL](260604_Bootstrapping_Semantic_Layer_From_Execution_For_Text_To_SQL.md) · 260604

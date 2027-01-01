# PV-SQL: Synergizing Database Probing and Rule-based Verification for Text-to-SQL Agents

**Source** arXiv preprint · 2026-04-19 · [original](https://arxiv.org/abs/2604.17653) · Yuan Tian, Tianyi Zhang (Purdue University)
**Difficulty** L2 · **Verdict** CORE
- **Code**: https://github.com/magic-YuanTian/PV-SQL

## Abstract

To address the difficulty Text-to-SQL systems have with deep contextual understanding of the subtle requirements of complex queries, this paper proposes the **PV-SQL** agentic framework. PV-SQL consists of two complementary components, **Probe** and **Verify**. The Probe component iteratively generates probing queries to look up actual records in the DB, thereby resolving ambiguity in value format, column semantics, and inter-table relationships. The Verify component extracts verifiable conditions via a rule-based method, constructs an executable checklist, and performs iterative SQL refinement. On the BIRD benchmark, it achieves execution accuracy **+5%** and valid efficiency score **+20.8%** over the best baseline while **consuming fewer tokens**.

⚠️ **The abstract's two headline margins come from two different backbones.** §6.1 states them separately: with **GPT-4o**, PV-SQL beats every baseline "by at least **4.69** and **12.56** absolute points" (EX / VES); with **GPT-4.1-mini**, "by at least **3.42** and **20.79**". The abstract's "5%" is the rounded GPT-4o EX margin and its "20.8%" is the GPT-4.1-mini VES margin — no single configuration delivers both. Absolute levels (GPT-4o, BIRD dev): **65.12 EX / 75.55 VES**, against best-baseline TA-SQL 60.43 EX and E-SQL 64.65 VES.

## Progression
- **prev** [Reflective Reasoning for SQL Generation](260110_Reflective_Reasoning_SQL_Generation.md) · 260110
- **next** [FlexSQL: Flexible Exploration and Execution Make Better Text-to-SQL Agents](260504_FlexSQL_Flexible_Exploration_Execution_Better_Text_to_SQL_Agents.md) · 260504
- **rival** [Efficient Ambiguity Resolution via Information-Guided Clarification for Text-to-SQL](260922_Paper_Efficient_Ambiguity_Resolution_Via_Information_Guided_Clarification_For_Text_To_SQL.md) · 260922 — both spend a budget to collapse ambiguity over candidate SQL, on different oracles — PV-SQL probes the database records, this asks the user

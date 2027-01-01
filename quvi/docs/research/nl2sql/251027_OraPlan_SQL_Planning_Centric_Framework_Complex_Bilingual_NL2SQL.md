# OraPlan-SQL: A Planning-Centric Framework for Complex Bilingual NL2SQL Reasoning

**Source** arXiv · 2025-10-27 · [original](https://arxiv.org/abs/2510.23870) · Marianne Menglin Liu\*, Sai Ashish Somayajula\*, Syed Fahad Allam Shah, Sujith Ravi, Dan Roth — **all Oracle AI** (\* equal contribution; `@oracle.com`)
**Difficulty** L3 · **Verdict** CORE

## Abstract

A framework that took 1st place in the Archer NL2SQL Challenge 2025. It uses a two-stage decomposition structure in which a Planner agent generates a step-by-step natural-language plan and a SQL agent converts it into executable SQL. The key innovation is a **feedback-guided meta-prompting** strategy based on failure-case clustering, which refines the planner without multiple sub-agents. For multilingual (English-Chinese) support, it generates alternative surface forms via entity-linking guidelines, and with plan diversification + majority voting it maintains 99%+ SQL validity while achieving execution accuracies of 55.0% in English and 56.7% in Chinese.

## Progression
- **prev** [Agentar-Scale-SQL: Orchestrated Test-Time Scaling for Text-to-SQL](250929_Agentar_Scale_SQL_Orchestrated_Test_Time_Scaling.md) · 250929
- **prev** [ReFoRCE: A Text-to-SQL Agent with Self-Refinement, Consensus Enforcement, and Column Exploration](250202_Paper_ReFoRCE_A_Text_To_SQL_Agent_With_Self_Refinement_Consensus_Enforcement_And_Column_Exploration.md) · 250202
- **peer** [DecoSearch: Complexity-Aware Routing and Plan-Level Repair for Text-to-SQL](260616_Paper_DecoSearch_Complexity_Aware_Routing_And_Plan_Level_Repair_For_Text_To_SQL.md) · 260616
- **see also** [The Death of Schema Linking? Text-to-SQL in the Age of Well-Reasoned Language Models (Distillery)](240814_Distillery_Death_of_Schema_Linking.md) · 240814

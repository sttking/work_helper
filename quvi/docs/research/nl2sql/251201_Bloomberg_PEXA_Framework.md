# Bloomberg AI Researchers Advance Text-to-SQL Accuracy with Multi-Agent PExA Framework

**Source** Bloomberg · 2025-12-01 · [original](https://www.bloomberg.com/company/stories/bloomberg-ai-researchers-advance-text-to-sql-accuracy-with-multi-agent-pexa-framework/) · Bloomberg (Tech At Bloomberg). **Named contributors** _(added 2026-08-01)_: **Tanmay Parekh** (Bloomberg Data Science Ph.D. Fellow, UCLA Samueli CS / UCLA NLP Group — *"worked on this during his internship this past summer"*), **Ella Hofmann-Coyle, Shuyi Wang, Sachith Sri Ram Kothur, Srivas Prasad, Yunmo Chen** of the **AI Engineering – Code Generation** team, *"which operates across the firm's Toronto and NY offices."* Srivas Prasad is quoted as **head of that team**.
**Difficulty** L2 · **Verdict** CORE

## Summary

- The Bloomberg AI research team developed the multi-agent PExA framework, inspired by software testing, to substantially improve Text-to-SQL accuracy.
- Three collaborating agents (Planner, Test Case Generator, SQL Proposer) operate in parallel, generating and verifying the final SQL through test-case-based evidence gathering.
- It achieved 70.20% execution accuracy on Spider 2.0 (Snow), a new performance record at the time of submission (September 2025).

## Progression
Where the vendor mainstream presents a general-purpose NL2SQL approach based on a multi-LLM pipeline and a semantic model, Bloomberg PExA applies a software-testing methodology to Text-to-SQL, presenting a new paradigm of finance-domain-specialized, test-case-based evidence gathering.

- **prev** [Practical Text-to-SQL for Data Analytics](241209_LinkedIn_SQL_Bot.md) · 241209
- **next** [Building DataBot: Always-On Data Assistant](260206_Building_DataBot_Always_On_Data_Assistant.md) · 260206
- **next** [Snowflake Cortex Analyst: Preventing Join Hallucinations and Double Counting](260201_Cortex_Analyst_Preventing_Join_Hallucinations.md) · 260201

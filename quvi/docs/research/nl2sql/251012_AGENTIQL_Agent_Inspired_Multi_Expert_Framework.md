# AGENTIQL: An Agent-Inspired Multi-Expert Framework for Text-to-SQL Generation

**Source** NeurIPS 2025 ER Workshop · 2025-10-12 · [original](https://arxiv.org/abs/2510.10661) · Omid Reza Heidari, Siobhan Reid, Yassine Yaakoubi
**Difficulty** L2 · **Verdict** CORE

## Abstract

To address the limitations of a single model's monolithic architecture in complex reasoning and schema diversity, this paper proposes an **agent-based multi-expert framework**. A reasoning agent decomposes the question, a coding agent generates sub-queries, and a refinement stage refines column selection. An **adaptive router** balances efficiency and accuracy by choosing between the modular pipeline and a baseline parser. On the Spider benchmark it achieves **86.07% EX** with a 14B model, and because several pipeline stages can run in parallel it achieves scalability.

## Progression
- **next** [MARS-SQL: Multi-Agent RL Framework for Text-to-SQL](251102_MARS_SQL_Multi_Agent_RL_Framework.md) · 251102
- **next** [A Multi-agent Text2SQL Framework using SLMs and Execution Feedback (MATS)](251221_Multi_agent_Text2SQL_Framework_using_SLMs_and_Execution_Feedback.md) · 251221

# AGRO-SQL: Agentic Group-Relative Optimization with High-Fidelity Data Synthesis

**Source** arXiv · 2025-12-29 · [original](https://arxiv.org/abs/2512.23366) · Cehua Yang, Dongyu Xiao, Junming Lin, Yuyang Song, Hanxu Yan (Sichuan University), Shawn Guo, Bryan Dai (IQuest Research), Wei Zhang, Jian Yang (Beihang University), Mingjie Tang (Sichuan University, corresponding)
**Difficulty** L3 · **Verdict** CORE

## Abstract

Progress in Text-to-SQL is constrained by a **shortage of high-quality training data** and **reasoning limits in complex scenarios**.
**Where [MARS-SQL(251102)](251102_MARS_SQL_Multi_Agent_RL_Framework.md) combined a 3-agent division of labor with RL, AGRO-SQL adds a data axis that synthesizes RL-ready data via an iterative data factory, achieving BIRD 72.10% with a single 8B model — rivaling a 32B multi-agent system.**
_(Note: the paper's own abstract claims only "state-of-the-art performance among single-model methods" and cites **no numbers** — the "rivals a 32B multi-agent system" framing is this doc's, and the verified tables qualify it: it holds on BIRD, where AGRO trained, and reduces to an SFT-level result on Spider.)_

**AGRO-SQL** proposes a dual data-centric + model-centric approach. On the data side, an **iterative data factory** synthesizes execution-verified RL-ready data; on the model side, **Agentic GRPO** strengthens multi-turn agent reasoning after a cold-start initialization. With a **single 8B model** it achieves BIRD **72.10%** and Spider **89.13%** — competing with 32B multi-agent systems.

## Progression
- **prev** [OmniSQL: Synthesizing High-quality Text-to-SQL Data at Scale](250304_OmniSQL_Synthesizing_Text_to_SQL_Data_At_Scale.md) · 250304
- **prev** [MARS-SQL: Multi-Agent RL Framework for Text-to-SQL](251102_MARS_SQL_Multi_Agent_RL_Framework.md) · 251102
- **prev** [PaVeRL-SQL: Partial-Match Rewards and Verbal RL for Text-to-SQL](250907_PaVeRL_SQL_Partial_Match_Rewards_Verbal_RL.md) · 250907 — NL-11: PaVeRL fractional reward vs AGRO sparse 0/1 agentic GRPO (PaVeRL differentiation table)
- **next** [Beyond Static Pipelines: Learning Dynamic Workflows for Text-to-SQL (SquRL)](260217_Beyond_Static_Pipelines_SquRL.md) · 260217
- **rival** [A Multi-agent Text2SQL Framework using SLMs and Execution Feedback (MATS)](251221_Multi_agent_Text2SQL_Framework_using_SLMs_and_Execution_Feedback.md) · 251221

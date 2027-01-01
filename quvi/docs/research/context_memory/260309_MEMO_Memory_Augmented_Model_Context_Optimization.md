# MEMO: Memory-Augmented Model Context Optimization for Robust Multi-Turn Multi-Agent LLM Games

**Source** arXiv · 2026-03-09 · [original](https://arxiv.org/abs/2603.09022) · Yunfei Xie, Kevin Wang, Bobby Cheng, Jianzhu Yao, Zhizhou Sha, Alexander Duffy, Yihan Xi, Hongyuan Mei, Cheston Tan, Chen Wei, Pramod Viswanath, Zhangyang Wang
**Difficulty** L3 · **Verdict** CORE

## Abstract

An inference-time framework that addresses the instability arising in multi-agent LLM game evaluation. MEMO combines two core mechanisms: (1) **Retention** (a persistent memory bank) that stores structured insights from self-play trajectories, and (2) **tournament-style prompt evolution** (Exploration) that leverages TrueSkill-based uncertainty-aware selection. It raises the average win rate from 25.1% to 49.5% on GPT-4o-mini and from 20.9% to 44.3% on Qwen-2.5-7B, achieved with only 2,000 self-play games per task. It shows the largest gains in negotiation and imperfect-information games, but RL still holds the advantage in perfect-information settings.

## Progression
- **prev** [AI Agents Need Memory Control Over More Context](260115_ACC_AI_Agents_Need_Memory_Control.md) · 260115
- **prev** [Live-Evo: Online Evolution of Agentic Memory from Continuous Feedback](260202_Live_Evo_Online_Evolution_Of_Agentic_Memory.md) · 260202
- **prev** [Learning to Remember: End-to-End Training of Memory Agents](260213_UMA_Learning_To_Remember_Memory_Agents.md) · 260213
- **next** [BOOKMARKS: Efficient Active Storyline Memory for Role-playing](260513_Paper_BOOKMARKS_Efficient_Active_Storyline_Memory_Role_playing.md) · 260513
- **next** [DeferMem: Query-Time Evidence Distillation via Reinforcement Learning for Long-Term Memory QA](260522_Paper_DeferMem_Query_Time_Evidence_Distillation_RL_Long_Term_Memory_QA.md) · 260522

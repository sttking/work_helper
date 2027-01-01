# MidTool: Mid-training Data Synthesis for Agentic Tool Use

**Source** arXiv preprint · 2026-08-20 · [original](https://arxiv.org/abs/2608.20314) · Fengqing Jiang, Yite Wang, Boyi Liu, Zhaoyang Wang, Canwen Xu, Zhewei Yao, Radha Poovendran, Yuxiong He
**Difficulty** L3 · **Verdict** CORE

## Abstract

Mid-training — a dedicated stage between pre-training and post-training — has been shown to strengthen reasoning-intensive abilities and software-engineering agency, but **general tool use has been left almost entirely to post-training**. MidTool is an open corpus-construction pipeline that combines large-scale web, PDF and code data with supervision **synthesized from real tool APIs, MCP skills and document-grounded workflows**, targeting four atomic capabilities: recognizing tool affordances, grounding arguments from context, composing tool-call workflows, and recovering from incomplete information. The resulting mixture, **MidTool-Mix (20.3B tokens, 11.22M samples)**, is used to mid-train Qwen3-4B-Base and Qwen3-8B-Base, followed by identical downstream SFT and RL. It consistently improves BFCLv3, τ²-Bench and MCP-Universe over SFT-only baselines, with RL compounding the gains. The authors also isolate a **capability boundary**: broad tool-use mid-training transfers widely but does *not* rescue deep-search-style exploratory behaviour.

## Progression
- **next** [Agentic Continual Pre-training for Data Science Agents](261212_Paper_Agentic_Continual_Pre_Training_For_Data_Science_Agents.md) · 261212 — a synthesized generic tool-use corpus for mid-training; here a data-science corpus verified by execution, plus repair trajectories kept only when verified
- **rival** [RODS: Reward-Driven Online Data Synthesis for Multi-Turn Tool-Use Agents](260617_Paper_RODS_Reward_Driven_Online_Data_Synthesis_For_Multi_Turn_Tool_Use_Agents.md) · 260617 — online reward-driven synthesis inside post-training vs. offline rule-budgeted synthesis before it
- **theoretical_motivation** [What's the deal with mid-training?](250102_What_Is_Mid_Training.md) · 250102

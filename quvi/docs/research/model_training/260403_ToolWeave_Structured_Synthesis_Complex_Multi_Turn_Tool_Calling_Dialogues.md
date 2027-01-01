# ToolWeave: Structured Synthesis of Complex Multi-Turn Tool-Calling Dialogues

**Source** arXiv preprint · 2026-04-03 · [original](https://arxiv.org/abs/2605.12521) · Dinesh Khandelwal, Gnana Prakash Punnavajhala, GPS Bhargav, Gaurav Pandey, Sachin Joshi, Hima Karanam, Dinesh Raghu
**Difficulty** L3 · **Verdict** CORE

## Abstract

Learning multi-turn tool-calling ability requires realistic synthetic dialogue data, but existing synthesis methods chain tools together meaninglessly and fail to ground parameters in user input or prior outputs, producing unrealistic dialogues. **ToolWeave** is a structured synthesis framework composed of (1) dependencies built into the tools, (2) goal-alignment filtering against the user objective, and (3) a fine-grained planning stage that explicitly tracks parameter provenance. The generated dialogues have a high multi-step ratio (45%), with parameter/tool-name hallucination greatly reduced. Llama-3.1-70B fine-tuned on ToolWeave data records 39.75% on BFCL-V3 multi-turn, substantially exceeding the previous SOTA (ToolFlow data, 23.50%).

## Progression
- **next** [Environment-free Synthetic Data Generation for API-Calling Agents](260718_Paper_Environment_Free_Synthetic_Data_Generation_For_API_Calling_Agents.md) · 260718 — no dependency graph and no environment; an LLM simulator conditioned on history supplies the state
- **peer** [SynAE: A Framework for Measuring the Quality of Synthetic Data for Tool-Calling Agent Evaluations](../agent_evaluation/260522_Paper_SynAE_Framework_Measuring_Quality_Synthetic_Data_Tool_Calling_Agents.md) · 260522

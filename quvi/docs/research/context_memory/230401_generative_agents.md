# Generative Agents: Interactive Simulacra of Human Behavior

**Source** arXiv · 2023-04-01 · [original](https://arxiv.org/abs/2304.03442) · Joon Sung Park, Joseph C. O'Brien (Stanford), Carrie J. Cai (Google Research), Meredith Ringel Morris (Google DeepMind), Percy Liang, Michael S. Bernstein (Stanford)
**Difficulty** L4 · **Verdict** CORE

## Abstract

**Building on [ReAct (221006)](../agent_engineering/221006_ReAct_Reasoning_And_Acting.md)'s establishment of the single Thought-Action-Observation loop, this paper adds memory-stream, reflection, and retrieval modules to present an agent architecture capable of long-term memory and emergent social behavior.**

This paper implements a system in which **25 AI agents, each with an individual personality and memory**, live autonomously in the virtual town "Smallville" using a large language model (LLM). Rather than following pre-scripted behavior, each agent accumulates experiences described in natural language, synthesizes them into higher-level reflections, and dynamically retrieves them to plan its actions. The most striking result is **emergent social behavior**: from only an initial seed setup, agents autonomously planned a party, spread rumors, and gathered on the day, with complex social behavior arising without human intervention. The agent architecture, composed of four core modules — memory stream, retrieval, reflection, and planning — became a foundation for subsequent LLM agent research.

## Progression
- **prev** [ReAct: Synergizing Reasoning and Acting in Language Models](../agent_engineering/221006_ReAct_Reasoning_And_Acting.md) · 221006
- **next** [Evo-Memory: Benchmarking LLM Agent Test-Time Learning with Self-Evolving Memory](251125_evo_memory.md) · 251125 — LLM-2 memory predecessor (2511 review)
- **next** [Universal LLM Memory Does Not Exist](251121_memory_isnt_one_thing.md) · 251121
- **next** [MemGPT: Towards LLMs as Operating Systems](231012_MemGPT_Towards_LLMs_As_Operating_Systems.md) · 231012 — MemGPT differentiates: LLM self-edits memory structure vs Generative Agents fixed structure
- **next** [Persona Engineering: A Field Guide to AI Synthetic Personas — Ishan Anand, InsightSciences.ai](../agent_evaluation/260729_Blog_Persona_Engineering_Field_Guide_AI_Synthetic_Personas_Ishan_Anand.md) · 260729 — origin artifact of the simulated-human line, before the question became how accurate the simulation is

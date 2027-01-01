# Information Fidelity in Tool-Using LLM Agents: A Martingale Analysis of the Model Context Protocol

**Source** arXiv · 2026-02-10 · [original](https://arxiv.org/abs/2602.13320) · Flint Xiaofeng Fan, Cheston Tan, Roger Wattenhofer, Yew-Soon Ong
**Difficulty** L4 · **Verdict** CORE

## Abstract

**[Toolformer(230209)](230209_Toolformer_Language_Models_Teach_Themselves_To_Use_Tools.md) internalized tool-use capability via self-supervised learning, and [DSPy(231005)](231005_DSPy_Compiling_Declarative_Language_Model_Calls.md) proposed declarative pipeline optimization, but there was no work mathematically analyzing the accumulation of information distortion that arises in sequential tool calls.**

This paper formalizes, via Martingale theory, the problem of **information-distortion propagation (error propagation)** that arises when an LLM agent calls tools sequentially. The key contribution is proving that cumulative distortion **increases linearly** while its deviation is **bounded by O(sqrt(T))**, preventing exponential failure. It develops a **hybrid metric** combining discrete fact matching and continuous semantic similarity, and validates the theoretical predictions on Qwen2-7B, Llama-3-8B, and Mistral-7B. Semantic weighting reduces distortion by **80%**, and periodic **re-grounding roughly every 9 steps** is shown to maintain error control, yielding principles for reliable agent deployment in the MCP (Model Context Protocol) framework.

## Progression
- **prev** [Toolformer: Language Models Can Teach Themselves to Use Tools](230209_Toolformer_Language_Models_Teach_Themselves_To_Use_Tools.md) · 230209
- **prev** [DSPy: Compiling Declarative Language Model Calls](231005_DSPy_Compiling_Declarative_Language_Model_Calls.md) · 231005
- **prev** [Actual LLM Agents Are Coming](../model_training/250311_Actual_LLM_Agents_Are_Coming.md) · 250311
- **prev** [MCE: Meta Context Engineering via Agentic Skill Evolution](../context_memory/260121_MCE_Meta_Context_Engineering_Via_Agentic_Skill_Evolution.md) · 260121
- **next** [SLEA-RL: Step-Level Experience Augmented Reinforcement Learning for Multi-Turn Agentic Training](../model_training/260318_SLEA_RL_Step_Level_Experience_Augmented_RL.md) · 260318
- **next** [LDP: An Identity-Aware Protocol for Multi-Agent LLM Systems](260309_LDP_Identity_Aware_Protocol_Multi_Agent_LLM.md) · 260309 — tool-call error: martingale propagation analysis (260210) -> LDP protocol-design prevention (identity routing/fallback/provenance)
- **peer** [A Taxonomy of Runtime Faults in Model Context Protocol Servers](260604_Paper_A_Taxonomy_Of_Runtime_Faults_In_Model_Context_Protocol_Servers.md) · 260604

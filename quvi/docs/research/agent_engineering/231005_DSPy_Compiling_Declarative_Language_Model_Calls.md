# DSPy: Compiling Declarative Language Model Calls into Self-Improving Pipelines

**Source** arXiv · 2023-10-05 · [original](https://arxiv.org/abs/2310.03714) · Omar Khattab, Arnav Singhvi, Paridhi Maheshwari, Zhiyuan Zhang, Keshav Santhanam, Sri Vardhamanan A, Saiful Haq, Ashutosh Sharma, Thomas T. Joshi, Hanna Moazam, Heather Miller, Matei Zaharia, Christopher Potts (Stanford NLP)
**Difficulty** L4 · **Verdict** CORE

## Abstract

**[ReAct(221006)](221006_ReAct_Reasoning_And_Acting.md) proposed an interleaved reasoning-acting pattern and [Toolformer(230209)](230209_Toolformer_Language_Models_Teach_Themselves_To_Use_Tools.md) proposed self-supervised tool-use learning, but there was no systematic way to automatically optimize an entire multi-module LLM pipeline against a metric.**

LLM-based pipelines generally rely on hand-crafted prompt engineering, requiring the prompt to be rewritten every time a pipeline stage changes. DSPy is a programming framework that expresses an LM pipeline as a **text-transformation graph of declarative modules**: it uses **signatures** (input/output specifications) instead of prompts, composes the pipeline from **modules** (abstractions over prompting techniques), and then has a **teleprompter/optimizer** automatically optimize the prompts and demonstrations to maximize a metric. With only a few minutes of compilation, GPT-3.5 achieves over 25% improvement over hand-crafted few-shot, llama2-13b-chat over 65%, and even a 770M T5 reaches GPT-3.5-level performance.

## Progression
- **prev** [ReAct: Synergizing Reasoning and Acting in Language Models](221006_ReAct_Reasoning_And_Acting.md) · 221006
- **prev** [Toolformer: Language Models Can Teach Themselves to Use Tools](230209_Toolformer_Language_Models_Teach_Themselves_To_Use_Tools.md) · 230209
- **next** [GEPA: Reflective Prompt Evolution Can Outperform Reinforcement Learning](../context_memory/250725_Paper_GEPA_Reflective_Prompt_Evolution_Outperform_RL.md) · 250725 — GEPA extends the DSPy lineage (shared authors Khattab, Zaharia, Potts); reflective prompt evolution as a DSPy-family optimizer
- **next** [Information Fidelity in Tool-Using LLM Agents: A Martingale Analysis of MCP](260210_Information_Fidelity_Tool_Using_LLM_Agents.md) · 260210
- **next** [Test-Driven AI Agent Definition (TDAD): Compiling Tool-Using Agents from Behavioral Specifications](260309_TDAD_Test_Driven_AI_Agent_Definition.md) · 260309
- **next** [Declarative Data Services (DDS): Structured Agentic Discovery for Composing Data Systems](260520_Paper_Declarative_Data_Services_Structured_Agentic_Discovery.md) · 260520
- **next** [CEDAR: Context Engineering for Agentic Data Science](../context_memory/260110_CEDAR_Context_Engineering_Agentic_Data_Science.md) · 260110
- **next** [SPL: Structured Prompt Language for Declarative Context Management](../context_memory/260223_SPL_Structured_Prompt_Language_Declarative_Context_Management.md) · 260223
- **next** [System Prompt Optimization with Meta-Learning](../context_memory/250514_Paper_MetaSPO_System_Prompt_Optimization_Meta_Learning.md) · 250514 — unlinked differentiation-table row: DSPy optimizes per-module, MetaSPO the cross-module system prompt
- **next** [MCE: Meta Context Engineering via Agentic Skill Evolution](../context_memory/260121_MCE_Meta_Context_Engineering_Via_Agentic_Skill_Evolution.md) · 260121 — MCE extends DSPy's compiler paradigm from prompts to files/code plus self-improving optimization strategy
- **rival** [Building scalable AI agents with modular prompt transpilation](260716_Blog_Building_Scalable_AI_Agents_With_Modular_Prompt_Transpilation.md) · 260716 — DSPy optimizes prompts (learned) vs deterministic template transpilation

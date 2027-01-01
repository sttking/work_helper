# SPEAR: Code-Augmented Agentic Prompt Optimization

**Source** arXiv preprint · 2026-05-25 · [original](https://arxiv.org/abs/2605.26275) · Mengyin Lu, Cong Feng, Huimin Han, Guangming Lu, Yu Sun, Xiaonan Ding, Shihui Long, Fengyi Li, Tanvi Motwani — **LinkedIn Corporation**
**Difficulty** L3 · **Verdict** CORE

## Abstract

Automatic prompt engineering (APE) rewrites prompts to raise downstream performance, but existing APE loops treat the optimizer itself as a fixed pipeline. This paper ports the code-as-action paradigm of CodeAct (Wang et al., 2024a) into APE and proposes **SPEAR (Sandboxed Prompt Engineer with Active Roll-back)**. SPEAR is a free-form agentic optimizer that autonomously decides when and how to use four tools — evaluate, python, set_prompt, and finish. The key tool is a Python sandbox: the optimizer writes and runs arbitrary Python over the current evaluation DataFrame to author structured error analysis itself, such as confusion matrices, error clustering, and per-group metrics. Two guardrails — auto-rollback on metric regression and an optional guard-metric floor — turn the long-horizon agent into a monotone-improving optimizer. Evaluated on three industrial LLM-as-judge suites (13 judge tasks: recruiter-intake, conversational-memory, query-refinement) + 7 BBH tasks + GSM8K, it wins on the primary metric of every industrial task.

## Progression
- **next** [SkillOpt: Agent Skills as Trainable Parameters](../agent_engineering/260630_Blog_SkillOpt_Agent_Skills_As_Trainable_Parameters.md) · 260630 — code-augmented agentic-optimizer framing
- **next** [Do Agent Optimizers Compound? A Continual-Learning Evaluation on Terminal-Bench 2.0](260715_Paper_Do_Agent_Optimizers_Compound_Continual_Learning_Evaluation_On_Terminal_Bench_2.md) · 260715 — tests whether monotone improvement survives across phases; regression control is what separates compounding methods
- **peer** [Textual Gradients are a Flawed Metaphor for Automatic Prompt Optimization](../context_memory/251215_Paper_Textual_Gradients_Flawed_Metaphor_Automatic_Prompt_Optimization.md) · 251215 · 「Graph-based Target Back-Propagation for Context Adaptation in Multi-LLM Agentic Systems」 · 260612 · [Towards Researcher Agents for Knowledge-Graph Question Answering](../ontology/260807_Paper_Towards_Researcher_Agents_For_Knowledge_Graph_Question_Answering.md) · 260807

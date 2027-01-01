# PEEK: Context Map as an Orientation Cache for Long-Context LLM Agents

**Source** arXiv preprint · 2026-05-20 · [original](https://arxiv.org/abs/2605.19932) · Zhuohan Gu, Qizheng Zhang, Omar Khattab, Samuel Madden (affiliations not specified on arXiv page; presumed MIT/Stanford)
**Difficulty** L3 · **Verdict** CORE

## Abstract
When an LLM agent works over recurring large contexts such as a document collection or a code repository, existing approaches preserve one of three things — the agent's **trajectory**, **passive access to raw material**, or **task-level strategies**. The paper argues none of these preserves what repeated same-context workloads actually need: **reusable orientation knowledge** — "what the context contains, how it is organized, and which entities, constants, and schemas have historically been useful" *about the recurring context itself*. PEEK caches this as a **context map**: "a small, constant-sized artifact in the agent's prompt that gives it a persistent peek into the external context." The map is maintained by a programmable cache policy with three modules: (1) a **Distiller** that extracts transferable knowledge from inference-time signals, (2) a **Cartographer** that translates it into structured edits, and (3) a **priority-based Evictor** that enforces a fixed token budget.

On **long-context reasoning and information aggregation**, PEEK improves over strong baselines by **6.3–34.0%** while using **93–145 fewer iterations** and incurring **1.7–5.8× lower cost** than the state-of-the-art prompt-learning framework, **ACE**. On **context learning**, it improves **solving rate by 6.0–14.0%** and **rubric accuracy by 7.8–12.1%**, at **1.4× lower cost than ACE**. The gains are reported to generalize across LMs and agent architectures, **including OpenAI Codex, a production-grade coding agent**.

> ⚠️ Two things the earlier summary got imprecise, now fixed above: the comparison baseline is specifically **ACE**, not unnamed "strong baselines" (all the cost multipliers are relative to ACE); and the second task family is **context learning** with two distinct metrics — *solving rate* and *rubric accuracy* — not "in-context learning ... accuracy".

## Progression
- **prev** [Learning When to Attend: Conditional Memory Access for Long-Context LLMs](260318_Learning_When_To_Attend_Conditional_Memory_Access.md) · 260318
- **prev** [SkillRAE: Agent Skill-Based Context Compilation for Retrieval-Augmented Execution](260511_SkillRAE_Agent_Skill_Based_Context_Compilation_Retrieval_Augmented_Execution.md) · 260511
- **see also** [KACE: Knowledge-Adaptive Context Engineering for Mathematical Reasoning](260530_Paper_KACE_Knowledge_Adaptive_Context_Engineering_For_Mathematical_Reasoning.md) · 260530

# Formal Skill: Programmable Runtime Skills for Efficient and Accurate LLM Agents

**Source** arXiv preprint · 2026-05-20 · [original](https://arxiv.org/abs/2605.19604) · Xi Zhang, Meijun Gao, Yuntian Zhao, Xinyu Tan, Yilun Yao, Feiyu Wang, Yanshu Wang, Dingsiyi, Tong Yang
**Difficulty** L2 · **Verdict** CORE

## Abstract

Skills in existing LLM agents remain largely informal: Markdown skills and instruction packs encode procedures as long natural-language documents, while function calling, **MCP servers**, and framework tools structure individual actions but **usually leave workflow state, policy enforcement, and completion discipline outside the skill itself**. This paper proposes **Formal Skill** — a runtime-native abstraction combining JSON metadata and action schemas, reliable Python executors, hook-governed control logic, **Formal Skill routing**, and **skill-local runtime state**. By moving reusable procedure from repeated prompt text into **executable state machines and hook policies**, it gives agents a token-efficient and *enforceable* control surface. The authors implement it in **FairyClaw**, an open-source event-driven runtime. On Harness-Bench it obtains highly competitive average scores while using substantially fewer tokens, with especially strong results on tasks that expose the role of Formal Skill.

## Progression
- **peer** [Library Drift: Diagnosing and Fixing a Silent Failure Mode in Self-Evolving LLM Skill Libraries](260520_Paper_Library_Drift_Diagnosing_Fixing_Silent_Failure_Mode_Self_Evolving_LLM_Skill_Libraries.md) · 260520

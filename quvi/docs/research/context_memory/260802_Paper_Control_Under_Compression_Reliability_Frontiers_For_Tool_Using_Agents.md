# Control Under Compression: Reliability Frontiers for Tool-Using Agents

**Source** arXiv preprint · 2026-08-02 · [original](https://arxiv.org/abs/2608.01056) · Yinghan Hou, Zongyou Yang (affiliations not listed on the arXiv abstract page)
**Difficulty** L3 · **Verdict** CORE

## Abstract

Tool-using agents are governed not only by task prompts but by **persistent system-side instructions** — tools, arguments, policies, execution protocols, recovery — which the paper names **agent control contexts (ACCs)**. Compressing an ACC cuts input cost, but existing prompt-compression evaluations never check whether the resulting **control remains operationally reliable**. **CompressAgent** is an **environment-verified** benchmark: **nine independently constructed ACCs**, **three task families**, **three fixed Qwen API model identifiers**, **six retained-context budgets**, **15,525 runs**. The result is a **nonlinear, method-dependent reliability frontier**. At **75% retained context**, generic rewriting and section-based compression reach **92.7%** and **92.4%** success against a **93.8%** full-context baseline — essentially free. Between **50% and 35%** methods **diverge sharply**; at **35%**, section-based / obligation-aware / generic rewriting score **47.0% / 39.0% / 19.9%**. From **25% down to 10%**, executable protocols become **fragile**. Reliability also varies substantially **across ACCs**, so universal compressor rankings are inappropriate and **per-context qualification** is required. Failure analysis: compression surfaces primarily as **tool-execution and action-parsing errors**. The conclusion recasts ACC compression from token reduction into a **runtime-reliability** problem evaluated through **executable outcomes**.

## Progression
- **prev** [Tool-Schema Compression Enables Agentic RAG Under Constrained Context Budgets](260524_Paper_Tool_Schema_Compression_Enables_Agentic_RAG_Under_Constrained_Context_Budgets.md) · 260524 — compression target widened from tool schemas to the whole persistent control surface
- **next** [Toward Reliable Context Compression for Long-Horizon Agents: An Empirical Study of Execution Instability](260806_Paper_Toward_Reliable_Context_Compression_For_Long_Horizon_Agents_An_Empirical_Study_Of_Execution_Instability.md) · 260806 — single-pass compression frontier; this makes recurrence rather than budget the variable

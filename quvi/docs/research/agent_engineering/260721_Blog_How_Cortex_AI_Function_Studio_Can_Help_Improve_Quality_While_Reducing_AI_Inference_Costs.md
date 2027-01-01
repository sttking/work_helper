# How Cortex AI Function Studio can help improve quality while reducing AI inference costs

**Source** Snowflake · 2026-07-21 · [original](https://www.snowflake.com/en/blog/engineering/cortex-ai-function-studio-optimization/) · Kyle Schmaus, Senior Software Engineer (Snowflake)
**Difficulty** L2 · **Verdict** CORE

## Summary

- Snowflake's Cortex AI Function Studio runs GEPA jointly over the prompt *and* the model choice, emitting a cost-quality Pareto frontier with dominated configurations pruned.
- On BANKING77 the un-optimized claude-sonnet-4-6 baseline (80% at 2.653 credits/1k rows) is dominated outright: the frontier reaches 84% at 1.155, and 75.5% for 0.048.
- Six candidate models reduce to three, and the baseline's own model is among the three eliminated — it appears on the frontier under no evolved prompt at all.

## Progression
The routing line in `inference` has priced model selection as a **runtime** decision — [Introducing Cursor Router](260722_Blog_Introducing_Cursor_Router.md) being the most recent, learning per-query routing in production. The prompt-optimization line, anchored by [GEPA: Reflective Prompt Evolution Can Outperform Reinforcement Learning](../context_memory/250725_Paper_GEPA_Reflective_Prompt_Evolution_Outperform_RL.md), has optimized prompts **at a fixed model**. This post joins them: GEPA is extended from prompt-only search to **joint prompt × model** search, and the output is an **offline Pareto frontier chosen against a labeled set** rather than a runtime routing policy. That is a meaningful difference in kind — an offline frontier is auditable and deployable as a fixed configuration, where a learned router is a live component — but it is a natural extension of two established lines rather than a new pole. The routing line already carries roughly ten curated members and GEPA itself is well-linked, so this is held at **KEEP**. It is the nth Snowflake installment in this collection but not a thesis repetition: it is the first of that series to land on the inference cost-quality axis rather than on serving or analytics.

- **prev** [GEPA: Reflective Prompt Evolution Can Outperform Reinforcement Learning](../context_memory/250725_Paper_GEPA_Reflective_Prompt_Evolution_Outperform_RL.md) · 250725 — GEPA extended from prompt-only search to joint prompt x model search
- **peer** [Introducing Cursor Router](260722_Blog_Introducing_Cursor_Router.md) · 260722
- **see also** [Inference Economics of Enterprise Coding Agents: A Case Study of Cloud vs. On-Premise LLMs](260713_Paper_Inference_Economics_Of_Enterprise_Coding_Agents_A_Case_Study_Of_Cloud_Vs_On_Premise_LLMs.md) · 260713

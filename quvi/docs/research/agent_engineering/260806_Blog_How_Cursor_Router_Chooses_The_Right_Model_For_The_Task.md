# How Cursor Router chooses the right model for the task

**Source** Cursor · 2026-08-06 · [original](https://cursor.com/blog/how-cursor-router-works) · Connor O'Keefe & Yuri Volkov (Cursor / Anysphere, Inc.)
**Difficulty** L2 · **Verdict** KEEP

## Summary

- The mechanism disclosure behind a shipped router, and it is two-stage: Compass scores task complexity 0–1 against a configurable threshold to decide whether a frontier model is warranted at all.
- If it is, a taxonomy router picks among frontier models on three axes: domains (backend, database, frontend), tasks (bug fixes, commands, testing) and modifiers (bounded edits, visual changes).
- Compass learns from behaviour, not labels: "Moving on to the next task is a strong positive signal, while correcting the agent is a strong negative one."

## Progression
This is installment two of a same-organization pair. [「Introducing Cursor Router」](260722_Blog_Introducing_Cursor_Router.md) announced the product and its economics while explicitly withholding the routing policy; this post supplies it, with calibration numbers and a per-model specialization map. Against the rest of the line, [「Session-Aware Agentic Routing: Continuity-Aware Model Selection」](260602_Blog_Session_Aware_Agentic_Routing_Continuity_Aware_Model_Selection.md) runs a **single-stage learned router** — one model maps request features to a model choice. This post's claim-level delta is the **decomposition**: a predicted-satisfaction *gate* is separated from a taxonomy *selector*, and an explicit uplift threshold plus a budget optimizer sit between them — with the observation that the gate and the selector key on different features.

- **prev** [Introducing Cursor Router](260722_Blog_Introducing_Cursor_Router.md) · 260722 — installment 2: the routing policy the launch post explicitly withheld
- **peer** [Session-Aware Agentic Routing: Continuity-Aware Model Selection for Long-Horizon LLM Agents](260602_Blog_Session_Aware_Agentic_Routing_Continuity_Aware_Model_Selection.md) · 260602 · [Beyond a Single Model: Building Mixture-of-Models Systems with vLLM Semantic Router](260721_Blog_Beyond_A_Single_Model_Building_Mixture_Of_Models_Systems_With_Vllm_Semantic_Router.md) · 260721

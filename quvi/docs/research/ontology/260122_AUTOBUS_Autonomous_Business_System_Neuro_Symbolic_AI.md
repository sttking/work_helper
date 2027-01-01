# Autonomous Business System via Neuro-symbolic AI

**Source** arXiv · 2026-01-22 · [original](https://arxiv.org/abs/2601.15599) · Cecil Pang (**AI Engineering, USA TODAY Co., Inc., New York** + Binghamton University SUNY), Hiroki Sayama (Binghamton University SUNY + Binghamton Center of Complex Systems + **Waseda Innovation Lab, Waseda University, Tokyo**)
**Difficulty** L2 · **Verdict** CORE
- **Code**: https://github.com/cecilpang/autobus-paper — a reference implementation of the case study, which the paper lists as one of its **two** stated contributions
> 🔴 **Three fabrications, verified by zero-occurrence search of the full text.**
> 1. **Every Prolog predicate in this document's code blocks is absent from the paper**: `customer_segment`, `subscription_status`, `engagement_score`, `eligible_for_campaign`, `target_audience`, `execute_campaign`, `send_notification` — **0 occurrences each**. The real case study is about *savable churns* filtered on product, monthly rate and churn-risk level, then on household income versus city median. The invented snippets were plausible Prolog for a plausible campaign, and a reader would have cited them as the paper's own.
> 2. **Every comparison target in the Differentiation table is absent**: `Palantir` **0**, `RPA`/`robotic process` **0**, `ReAct` **0**, `low-code`/`no-code` **0**. The paper's related work is an entirely different set of citations (see below).
> 3. **The results table contained no numbers** ("acceleration achieved", "drastically shortened"). Table I in the paper gives concrete figures — **2 days vs 2 weeks** end-to-end — together with the caveat that the baseline is an *estimate*, not a measurement.

## Abstract
The modern business environment demands continuous reconfiguration of cross-departmental processes, yet most enterprise systems remain stuck in siloed departments, rigid workflows, and hardcoded automation. LLMs are strong at interpreting natural language and synthesizing unstructured information, but lack deterministic, auditable execution of complex business logic. This paper introduces AUTOBUS, a neuro-symbolic architecture integrating LLM-based AI agents, predicate-logic programming, and business-semantics-centric enterprise data. It models a business initiative as an interrelated task network with explicit pre/post-conditions, required data, evaluation rules, and API-level actions, and organizes enterprise data into a knowledge graph to guarantee the grounding of reasoning and semantic consistency.

## Progression
- **next** [Liquid Interfaces: Dynamic Ontology for Autonomous Systems](260129_Liquid_Interfaces_Dynamic_Ontology_Autonomous_Systems.md) · 260129

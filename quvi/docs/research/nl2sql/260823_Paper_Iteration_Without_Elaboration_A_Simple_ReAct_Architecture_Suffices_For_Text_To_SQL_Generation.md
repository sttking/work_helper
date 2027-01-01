# Iteration Without Elaboration: A Simple ReAct Architecture Suffices for Text-to-SQL Generation

**Source** arXiv preprint · 2026-08-23 · [original](https://arxiv.org/abs/2608.22651) · Jian Lu, Haiwei Yu, Raymond M Xiong, Anru Zhang, Danyang Zhuo (affiliations not listed on the arXiv abstract page)
**Difficulty** L2 · **Verdict** KEEP
- **Source access**: arXiv abstract page only (no PDF read). The 15 relational operations in the DSL, the compiler from DSL to SQL, the baselines the 8× speedup is measured against, and the ablation design are reconstructed from the abstract and are **unverified**.

## Abstract

Modern Text-to-SQL systems have become elaborate — schema-linking modules, retrieval-augmented prompting, candidate generation, multi-stage refinement — and each addition buys accuracy at a cost in latency and engineering surface. **ReAct-SQL** is the negative case: a **zero-shot ReAct-style framework** built on nothing but iterative reasoning over a **constrained action space**, defined as a **typed Domain-Specific Language of 15 relational operations** rather than free-form SQL. The model issues DSL calls incrementally, observes **compiled-SQL execution feedback**, and revises its reasoning through that interaction. On corrected **BIRD mini-dev** and **EHR-SQL** it reaches **84.5%** and **73.9%** accuracy — matching substantially more elaborate baselines while running **up to 8× faster**. Incremental ablations separate the two ingredients: **iteration primarily improves grounding**, while **the DSL improves compositional reliability**.

## Progression
- **prev** [Agentic NL2SQL to Reduce Computational Costs](251016_Agentic_NL2SQL_to_Reduce_Computational_Costs.md) · 251016 — simple loop for cost; this claims architectural parity, not a cheaper wrapper
- **rival** [DecoSearch: Complexity-Aware Routing and Plan-Level Repair for Text-to-SQL](260616_Paper_DecoSearch_Complexity_Aware_Routing_And_Plan_Level_Repair_For_Text_To_SQL.md) · 260616 — routing gate accepts elaboration for hard queries; this removes the branch
- **peer** [Introducing Spotter: Your AI Analyst](241113_blog_thoughtspot_spotter_ai_analyst.md) · 241113 · [A Cost-Aware Agentic Architecture for NL-to-SQL over Nested Enterprise Schemas, with a New Benchmark](260904_Paper_A_Cost_Aware_Agentic_Architecture_For_NL_To_SQL_Over_Nested_Enterprise_Schemas_With_A_New_Benchmark.md) · 260904
- **next** [Rethinking Decomposition: A Controlled Pilot Study of Agentic Text-to-SQL](261127_Paper_Rethinking_Decomposition_A_Controlled_Pilot_Study_Of_Agentic_Text_To_SQL.md) · 261127 — isolates question decomposition with context, prompts and repair fixed; no significant gain over direct generation at 2–3× latency

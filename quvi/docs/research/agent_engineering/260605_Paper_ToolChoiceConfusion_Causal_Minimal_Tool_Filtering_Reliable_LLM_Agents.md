# ToolChoiceConfusion: Causal Minimal Tool Filtering for Reliable LLM Agents

**Source** arXiv preprint · 2026-06-05 · [original](https://arxiv.org/abs/2606.06284) · Rahul Suresh Babu, Laxmipriya Ganesh Iyer — both list themselves as **Independent Researcher, United States of America** (emails at bu.edu and northeastern.edu)
**Difficulty** L3 · **Verdict** CORE

## Abstract
As an LLM agent's tool menu grows, wrong-tool calls, premature actions, and token cost increase, degrading reliability·efficiency. Most existing tool selection optimizes semantic relevance — exposing tools whose names·descriptions match the query. This paper argues that **relevance alone is not enough**: even if a tool is related to the task, it may be unnecessary or premature at the current step. The authors propose **Causal Minimal Tool Filtering (CMTF)** — a **training-free** method that selects tools by a causal-sufficiency criterion, using a lightweight **precondition-effect contract** to expose only the **minimal next-step tool frontier** needed to take one step forward from the current state toward the user goal. ✅ (An earlier reading recorded the rigor signal as "thin." That was an abstract-only artifact: the body carries a formal problem statement, the frontier algorithm, a six-method per-baseline table, and a §9 threats-to-validity section. The curation verdict of **KEEP** stands on differentiation grounds — the tool-selection line is crowded — not on rigor.)

## Progression
- **next** [GIST-CMTF: Goal-State Inference for Causal Minimal Tool Filtering in LLM Agents](260615_Paper_GIST_CMTF_Goal_State_Inference_For_Causal_Minimal_Tool_Filtering_In_LLM_Agents.md) · 260615 — The direct predecessor (same lead author); CMTF assumes the goal and filters tools, GIST adds a goal-state inference layer
- **rival** [Outcome-Aware Tool Selection for Semantic Routers: Latency-Constrained Learning Without LLM Inference](260313_Outcome_Aware_Tool_Selection_For_Semantic_Routers.md) · 260313 — Learned vs training-free contract
- **rival** [ToolAnchor: Anchoring Counterfactual Context to Boost Agentic Tool-use Capability](../model_training/260714_Paper_ToolAnchor_Anchoring_Counterfactual_Context_To_Boost_Agentic_Tool_Use_Capability.md) · 260714 — mirror problem: which-tool-to-expose filtering vs why-a-shown-tool-is-ignored
- **peer** [Squeez: Task-Conditioned Tool-Output Pruning for Coding Agents](../context_memory/260404_Squeez_Task_Conditioned_Tool_Output_Pruning.md) · 260404

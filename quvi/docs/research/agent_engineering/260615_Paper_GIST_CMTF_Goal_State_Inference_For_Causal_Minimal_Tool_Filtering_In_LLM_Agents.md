# GIST-CMTF: Goal-State Inference for Causal Minimal Tool Filtering in LLM Agents

**Source** arXiv preprint · 2026-06-15 · [original](https://arxiv.org/abs/2606.16813) · Rahul Suresh Babu, Rohit Shukla (affiliation not stated)
**Difficulty** L2 · **Verdict** KEEP

## Abstract
Causal Minimal Tool Filtering (CMTF) improves the reliability of tool-augmented LLM agents by exposing only the minimal tools needed to advance one step from the current state toward the goal. But CMTF **assumes the goal is already fixed**. For an ambiguous request like "handle my appointment," even if the agent follows a *valid causal tool path*, **wrong-goal execution that executes toward an unintended goal** occurs. GIST-CMTF places a **goal-inference layer** ahead of CMTF — it predicts candidate symbolic goals, estimates ambiguity, applies CMTF when it is clear enough, and **proposes clarification as one causal action** when it is ambiguous. Across 7 model backends, 6 filtering methods, and 120 controlled tasks, it raises task success from 80.1% (top-goal CMTF) to **97.0%** and lowers wrong-goal execution from 19.4% to 2.5%, while preserving single-tool exposure efficiency and using fewer tokens than the all-tools alternative.

## Progression
- **prev** [ToolChoiceConfusion: Causal Minimal Tool Filtering for Reliable LLM Agents](260605_Paper_ToolChoiceConfusion_Causal_Minimal_Tool_Filtering_Reliable_LLM_Agents.md) · 260605 — The direct predecessor (same lead author); CMTF assumes the goal and filters tools, GIST adds a goal-state inference layer
- **peer** [Outcome-Aware Tool Selection for Semantic Routers: Latency-Constrained Learning Without LLM Inference](260313_Outcome_Aware_Tool_Selection_For_Semantic_Routers.md) · 260313

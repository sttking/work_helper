# Why Does CLAUDE.md Keep Growing? Catastrophic Remembering in Agentic Coding

**Source** arXiv preprint · 2026-08-11 · [original](https://arxiv.org/abs/2608.11095) · Kushal Chakrabarti (affiliation not listed on the arXiv abstract page)
**Difficulty** L3 · **Verdict** CORE
- **Source access**: arXiv abstract page only (no PDF read). The derivation of the O(2^|D|) deletion cost, the repository-selection criteria, the survival-analysis setup behind the log-hazard figure, and the IFEval/WildIFEval inversion procedure are reconstructed from the abstract and are **unverified**.

## Abstract

Agentic coding READMEs like `CLAUDE.md` **grow without bound** in real repositories, stopping only when the repository retires or someone rewrites the file wholesale. The author traces this to **imperfect recall**: appending an instruction is always cheap, but once an instruction's **rationale is gone**, deleting it without risking a correctness regression costs **O(2^|D|)** in a prompt of |D| instructions. The resulting divergence is named **catastrophic remembering** — the inverse of the catastrophic forgetting that continual learning is organized around. The phenomenon is characterized across **247,694 instruction lifetimes in 1,867 repositories**: agentic prompts grow without bound, **more than tripling over their lifetime (+226%)**, gaining **+4.9 net instructions every commit**; and the **older an instruction gets, the less likely it is to be deleted** (log-hazard **−0.032/commit**). The proposed fix is **prompt comments**: inverting IFEval yields verifiable worlds whose optimal prompts are known, and there **comments encoding latent reasoning remove 99.3% of excess instructions (+211.3% → +1.4%)**. Applying the same inversion to **WildIFEval**, prompt comments improve real-world agentic instruction-following by up to **23.1%**. The closing line: *"If English is the new code, why don't we have comments yet?"*

## Progression
- **rival** [Retain or Consolidate? Budget-Dependent Operator Selection for Language Agent Memory](260720_Paper_Retain_Or_Consolidate_Budget_Dependent_Operator_Selection_Language_Agent_Memory.md) · 260720 — retention value under budget vs. removal verification cost as the binding term
- **peer** [Control-Plane Placement Shapes Forgetting: An Architectural Study of Agent Memory Across Thirteen System Configurations](260614_Paper_Control_Plane_Placement_Shapes_Forgetting_Architectural_Study_Agent_Memory.md) · 260614

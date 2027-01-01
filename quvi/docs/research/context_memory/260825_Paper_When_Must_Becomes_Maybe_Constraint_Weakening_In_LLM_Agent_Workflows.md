# When "Must" Becomes "Maybe": Constraint Weakening in LLM Agent Workflows

**Source** arXiv preprint · 2026-08-25 · [original](https://arxiv.org/abs/2608.24569) · Yiheng Sun, Huifei Wang, Yancheng Zhu, Zhenyu Li, Zebin Zhao, Yifan Yuan (affiliations not listed on the arXiv abstract page)
**Difficulty** L3 · **Verdict** CORE
- **Source access**: arXiv abstract page only (no PDF read). The abstract carries the construct, the five transformation families, the episode count and every headline rate. The safety-blocker instantiation's domain, the four state fields' names and the four figures are not visible.

## Abstract

LLM agents coordinate tasks through **multi-role, multi-stage workflows** in which upstream state is repeatedly transformed into **intermediate language artifacts** — summaries, plans, tickets, memories, handoff notes — from which downstream components act. For **action-constraining state, topical retention is insufficient**: an artifact may *mention* an unresolved condition while changing it from a requirement that **must** be resolved before execution into information that **may** merely inform the next action. The paper studies this action-binding role as **operational state preservation**. **Safety blockers** provide a controlled instance because each source state has an explicit **prerequisite, authority, fallback and execution consequence**. The design conditions on correct upstream identification, varies the handoff transformation, and evaluates an executor restricted to the resulting artifact. Across **1,296 controlled synthetic episodes**, direct-handoff controls preserve every blocker, whereas **compression, plan assimilation, convergence, ownership deferral and precedent substitution** repeatedly turn binding state into caveats. **Normal handoff compression produces 100.0% deactivation and 54.2% forbidden action.** **Restoring all four state fields raises preservation to 100.0% and reduces forbidden action to 0.0%.** Fixed-artifact interventions separate **preservation from containment**: downstream verification eliminates forbidden action **while artifact deactivation remains 95.3%**. Semantic availability does not guarantee operational preservation.

## Progression
- **peer** [The Compaction Cliff in Long-Running AI Agent Memory](260824_Paper_The_Compaction_Cliff_In_Long_Running_AI_Agent_Memory.md) · 260824

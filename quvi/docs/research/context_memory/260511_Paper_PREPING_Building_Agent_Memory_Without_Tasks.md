# PREPING: Building Agent Memory without Tasks

**Source** arXiv preprint · 2026-05-11 · [original](https://arxiv.org/abs/2605.13880) · Yumin Choi, Sangwoo Park, Minki Kang, Jinheon Baek, Sung Ju Hwang (**KAIST**; Sung Ju Hwang also **DeepAuto.ai**)
**Difficulty** L3 · **Verdict** CORE

## Abstract

Agent memory is generally built either (a) offline from curated demonstrations or (b) online from post-deployment interaction. But either way, it faces a *cold-start gap* when first dropped into a new environment — a situation with no task-specific experience yet. This paper studies **pre-task memory construction** — can an agent build procedural memory using only self-generated synthetic practice, *before observing* the target environment's tasks? Naive synthetic interaction becomes redundant, infeasible, and uninformative *unless one controls what to practice and what to store*. This paper proposes **Preping** — a proposer-guided memory construction framework. *Proposer memory* serves as the control state: the Proposer generates synthetic tasks, the Solver executes them, and the Validator selects memory-insertable trajectories and provides feedback for future proposals. In AppWorld, BFCL v3, and MCP-Universe experiments, Preping greatly surpasses the no-memory baseline and is competitive with playbook-based methods, while being **2.99× lower in deployment cost on AppWorld and 2.23× lower on BFCL v3 *than online memory construction*** (the comparator the earlier summary left unnamed). The core gain comes not from synthetic volume but from *proposer-side control of feasibility, redundancy, and coverage + selective memory update*.

⚠️ **The setting's one hard input is documentation.** "A construction procedure may inspect **𝒟 (documentation)**, call tools in E, and observe environment feedback, but it has **no access to target-environment task experience**." Documentation is what makes grounded proposals possible at all, and it is also the paper's sole stated limitation.

⚠️ **There are two memories with an asymmetric update rule, not one control state feeding a store.** *Proposer memory* `M_prop` is construction-time only; *solver memory* `M_sol` is what ships. "**All experience (including rejected tasks) updates proposer memory** and shapes future practice, while **only feasible task-trajectory pairs are eligible for solver memory**." The separation is deliberate: "signals useful for controlling practice, such as rejected tasks, repeated tool use, and coverage imbalance, **should not necessarily be exposed as procedural guidance during deployment**."

## Progression
- **prev** [From Raw Interaction to Reusable Knowledge: Rethinking Memory for AI Agents](260310_blog_microsoft_research_plugmem_rethinking_memory.md) · 260310
- **prev** [Memanto: Typed Semantic Memory with Information-Theoretic Retrieval for Long-Horizon Agents](260423_Memanto_Typed_Semantic_Memory_Information_Theoretic_Retrieval_Long_Horizon_Agents.md) · 260423
- **next** [BOOKMARKS: Efficient Active Storyline Memory for Role-playing](260513_Paper_BOOKMARKS_Efficient_Active_Storyline_Memory_Role_playing.md) · 260513

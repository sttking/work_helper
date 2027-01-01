# Decocted Experience Improves Test-Time Inference in LLM Agents

**Source** arXiv preprint · 2026-04-06 · [original](https://arxiv.org/abs/2604.04373) · Maohao Shen, Kaiwen Zha, J. Jon Ryu, Gregory Wornell (**MIT**) · Zexue He (**Stanford**) · Zhang-Wei Hong, Prasanna Sattigeri (**MIT-IBM Watson AI Lab**) · Siru Ouyang (**UIUC**) · Suhas Diggavi (**UCLA**)
**Difficulty** L3 · **Verdict** CORE

## Abstract
As a way to improve LLM performance without changing model parameters, the paper points out that existing test-time scaling (longer reasoning, sampling, search) can cause increased cost and inefficient exploration, and explores **context** as a complementary scaling axis. It systematically analyzes how to build effective context from experience, and presents as the core mechanism **decocted experience** — the process of extracting the essence from experience, organizing it coherently, and retrieving relevant information to build effective context. It is validated on math-reasoning, web-browsing, and software-engineering tasks.

⚠️ **This is an *analysis* paper, not a system paper.** It "present[s] a **detailed analysis** of experience-augmented agents" built on a deliberately **minimal instantiation** — flat memory, one retained successful trajectory per problem, top-K embedding retrieval, plain concatenation — and studies what makes that scalable. There is no proposed framework to adopt; the contribution is the set of findings below.

⚠️ **Verification note**: the results sections themselves (`sec:scaling_behavior`, `sec:analysis`, `sec:concept_tree`) and every result figure **failed to render** in both the arXiv HTML and ar5iv — internal references appear as unresolved `LABEL:` markers and the rendered body jumps from §2.2 straight to "3 Concluding Remarks". Everything recorded below comes from the abstract, introduction (which states each finding explicitly), problem setup, concluding remarks and the complete appendices; **no numeric result tables were available to check**.

## Progression
[Scaling LLM Test-Time Compute Optimally can be More Effective than Scaling Model Parameters (240806)](../foundations/240806_Scaling_LLM_Test_Time_Compute.md) proved that optimally allocating test-time compute is more effective than scaling model size, laying the academic foundation for the "scale up inference" paradigm. As an extension of that line, this paper proposes **context** — not compute — as a complementary axis of test-time scaling, and systematically analyzes how refined context extracted from experience (decocted experience) effectively guides the reasoning of LLM agents.

- **prev** [Scaling LLM Test-Time Compute Optimally can be More Effective than Scaling Model Parameters](../foundations/240806_Scaling_LLM_Test_Time_Compute.md) · 240806
- **next** [Stateful Reasoning via Insight Replay](260514_Paper_Stateful_Reasoning_Via_Insight_Replay.md) · 260514

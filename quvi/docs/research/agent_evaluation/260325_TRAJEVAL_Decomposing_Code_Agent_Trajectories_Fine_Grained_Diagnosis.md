# TRAJEVAL: Decomposing Code Agent Trajectories for Fine-Grained Diagnosis

**Source** arXiv · 2026-03-25 · [original](https://arxiv.org/abs/2603.24631) · Myeongsoo Kim, Dingmin Wang, Siwei Cui, Farima Farmahinifarahani, Terry Yue Zhuo, Shweta Garg, Baishakhi Ray, Rajdeep Mukherjee, Varun Kumar
**Difficulty** L2 · **Verdict** CORE

> ⚠️ **The paper was retitled in v2 (2026-05-26) to "Coherence Collapse: Diagnosing Why Code Agents Fail After Reaching the Right Code."** TRAJEVAL is now the *method* inside it, not the title. This document's filename and heading still carry the v1 title — a rename is a structural change outside this skill's scope, flagged for a later `build_catalog.py mv`.
> **Version note — the central finding was replaced, not merely revised.** v1's headline was *over-exploration*: "every agent reviews ~22× more functions than necessary," with real-time feedback worth **+2.2–4.6pp**. Neither claim survives into v2 — the terms "22x" and "over-exploration" no longer appear, and the feedback result is restated far more cautiously as **+3.0pp directional on GPT-5 at p=0.08 (not significant)**. v2's thesis is close to the *opposite* emphasis: the dominant failure of capable models **is not localization at all**. Anything citing this doc for the 22× figure should be repointed.

## Abstract
Code agents resolve 65–70% of SWE-bench Verified issues, but Pass@1 cannot say why the rest fail — and capable-model failures are **systematically misdiagnosed without trajectory data**. TRAJEVAL is a *training-free* decomposition of agent trajectories into **reference-patch-aligned** search, read, and edit stages, applied across **16,758 trajectories spanning three architectures and seven models**.
**An extension, within the CA(paper)-5 progression, of how 「SlopCodeBench (260325)」 quantified long-horizon degradation: an approach that decomposes the trajectory into search/read/edit stages to diagnose failure causes in fine detail.**
The finding that organizes the paper: **60–69% of failures on SWE-Agent and OpenHands reach and edit the correct functions yet still produce incorrect patches**, and the pattern persists for most models on the bash-only LiveSWEAgent. Within that Edit-Quality residual the largest theme is **Coherence Collapse** — the agent reaches correct code and then overwrites or thrashes it — replicating across SWE-bench Verified and the multilingual PolyBench Verified. In **5 cases the agent produced a patch bit-identical to the gold reference mid-trajectory and destroyed it later**; an edit-commit checkpoint recovers all 5 against the SWE-bench Docker harness. A reference-free consensus-driven variant yields a directional **+3.0pp Pass@1 on GPT-5 (p=0.08)**.

## Progression
- **prev** [Reflexion: Language Agents with Verbal Reinforcement Learning](../agent_engineering/230320_Reflexion_Language_Agents_With_Verbal_Reinforcement_Learning.md) · 230320
- **prev** [SWE-bench: Can Language Models Resolve Real-World GitHub Issues?](231010_SWE_Bench_Can_Language_Models_Resolve_Real_World_GitHub_Issues.md) · 231010
- **see also** [ToolFailBench: Diagnosing Tool-Use Failures in LLM Agents](260706_Paper_ToolFailBench_Diagnosing_Tool_Use_Failures_In_LLM_Agents.md) · 260706

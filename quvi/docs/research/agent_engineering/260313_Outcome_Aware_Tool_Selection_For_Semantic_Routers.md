# Outcome-Aware Tool Selection for Semantic Routers: Latency-Constrained Learning Without LLM Inference

**Source** arXiv preprint · 2026-03-13 · [original](https://arxiv.org/abs/2603.13426) · Huamin Chen, Xunzhuo Liu (**vLLM Semantic Router project**), Junchen Jiang (Tensormesh / UChicago), Bowei He, Xue Liu (MBZUAI / McGill)
**Difficulty** L2 · **Verdict** CORE

## Abstract

This work addresses the problem that, in the semantic router of an LLM inference gateway, tool selection sits on the critical request path, so millisecond-level added latency accumulates across millions of requests. **Rather than hiding that cost behind an overlapped round-trip, this work *removes* it, pushing all outcome-aware learning into offline embedding interpolation so that serving remains a training-free single-digit-millisecond CPU cosine search with no LLM in the loop.** It proposes OATS (Outcome-Aware Tool Selection), which, through an offline process that interpolates a tool's embedding toward the centroid of the queries the tool succeeded on in the past, improves tool-selection accuracy without adding parameters, latency, or GPU cost at serving time. On MetaTool (199 tools, 1,287 test queries) it raises NDCG@5 from 0.869 to 0.940, and on ToolBench (2,413 APIs, 180 test queries) from 0.834 to 0.848. All mechanisms run within a single-digit millisecond CPU budget (p50 3.5–4.4 ms). ⚠️ On ToolBench, however, a plain **BM25 lexical baseline (0.853) still edges out OATS (0.848)** — the method's clear win is on MetaTool.

## Progression
- **next** [SkillSight: Seeing Through Shared Descriptions for Accurate Skill Retrieval](260721_Paper_SkillSight_Seeing_Through_Shared_Descriptions_For_Accurate_Skill_Retrieval.md) · 260721
- **next** [Separate Field Scoring Protects Unused Tools When Agents Pool Tool-Use Experience](261022_Paper_Separate_Field_Scoring_Protects_Unused_Tools_When_Agents_Pool_Tool_Use_Experience.md) · 261022 — OATS pulls a used tool's embedding toward its successful queries; this shows that blending usage into the index costs tools with no usage, and scores usage as a separate field
- **rival** [ToolChoiceConfusion: Causal Minimal Tool Filtering for Reliable LLM Agents](260605_Paper_ToolChoiceConfusion_Causal_Minimal_Tool_Filtering_Reliable_LLM_Agents.md) · 260605 — Learned vs training-free contract

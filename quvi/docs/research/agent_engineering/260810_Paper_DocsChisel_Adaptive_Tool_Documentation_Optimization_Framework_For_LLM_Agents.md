# DOCSCHISEL: Adaptive Tool Documentation Optimization Framework for LLM Agents

**Source** arXiv preprint · 2026-08-10 · [original](https://arxiv.org/abs/2608.10037) · You Lu, Kun Zhang, Bihuan Chen, Xin Peng (affiliations not listed on the arXiv abstract page)
**Difficulty** L2 · **Verdict** KEEP
- **Source access**: arXiv abstract page only (no PDF read). The empirical study's scale (how many tools, domains, backbones, paradigms), the taxonomy of information fields, the issue-identification procedure over failed traces, and the benchmark identities are reconstructed from the abstract and are **unverified**.

## Abstract

LLM agents increasingly rely on external tools, which makes **tool documentation a critical grounding resource** — yet existing work improves tool-*use* capability while treating documentation as a **fixed input**. Recent attempts to rewrite or compress documentation do so **without adapting to observed agent behaviour**. This paper runs a **large-scale empirical study** on tool documentation and reports two findings: existing tool documentation shows **substantial heterogeneity in its information fields**, and the effectiveness of a given field is **highly dependent on the task domain, LLM backbone, and agent paradigm** — so **no fixed tool documentation can consistently generalize** across agent settings. Motivated by this, the authors propose **DocsChisel**, which **analyzes failed execution traces** of a target agent to identify documentation-related issues, then **iteratively adds, removes, and refines information fields per tool**. Against **EasyTool** and **DRAFT**, DocsChisel improves task success rate by **95.89% over the original documentation** and by **75.15% on average over the baselines**, at limited optimization time and token overhead.

## Progression
- **prev** [Deep Agents v0.7](260729_Blog_Deep_Agents_v0_7.md) · 260729 — DocsChisel argues Deep Agents v0.7's one-shot 43% description trim is the wrong axis alone: which fields help is setting-dependent
- **rival** [Tool-Schema Compression Enables Agentic RAG Under Constrained Context Budgets](../context_memory/260524_Paper_Tool_Schema_Compression_Enables_Agentic_RAG_Under_Constrained_Context_Budgets.md) · 260524 — docs as fixed-and-to-be-trimmed vs. docs as a per-setting adaptive artifact
- **peer** [SkillSight: Seeing Through Shared Descriptions for Accurate Skill Retrieval](260721_Paper_SkillSight_Seeing_Through_Shared_Descriptions_For_Accurate_Skill_Retrieval.md) · 260721

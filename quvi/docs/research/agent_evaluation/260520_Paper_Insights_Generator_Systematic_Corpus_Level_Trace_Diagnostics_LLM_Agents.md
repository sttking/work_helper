# Insights Generator: Systematic Corpus-Level Trace Diagnostics for LLM Agents

**Source** arXiv 2605.21347 · 2026-05-20 · [original](https://arxiv.org/abs/2605.21347) · Akshay Manglik, Apaar Shanker, Kaustubh Deshpande, Jason Qin, Yash Maurya, Veronica Chatrath, Vijay S. Kalmath, Levi Lentz, Yuan (Emily) Xue — **Scale AI** (`research@scale.com`)
**Difficulty** L3 · **Verdict** CORE

## Abstract
Diagnosing LLM agent failures is still largely manual: practitioners inspect a small subset of traces, form ad-hoc hypotheses, and iterate — which misses patterns that only emerge across *trace populations* and does not scale to production corpora where a single trace spans tens of thousands of tokens. The paper **formalizes corpus-level trace diagnostics** as a task distinct from single-trajectory debugging (given a corpus, produce grounded natural-language insights characterizing systematic behavioral patterns across trace groups, each linked to supporting evidence) and proposes **Insights Generator (IG)**, a multi-agent system that answers diagnostic questions by *proposing and testing hypotheses* across the corpus to produce an evidence-backed report. Human experts using IG reports improved scaffold performance by **30.4pp** over the unmodified baseline scaffold, and coding agents leveraging IG-derived insights showed consistent gains. Across benchmarks IG's **scout-investigator** architecture reaches detection coverage *comparable* to competing approaches, while domain experts rated IG reports as leading on depth and evidence quality.

## Progression
- **prev** [AgentAtlas: Beyond Outcome Leaderboards for LLM Agents](260519_Paper_AgentAtlas_Beyond_Outcome_Leaderboards_LLM_Agents.md) · 260519

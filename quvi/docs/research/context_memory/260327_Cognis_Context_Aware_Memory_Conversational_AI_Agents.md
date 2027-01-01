# Cognis: Context-Aware Memory for Conversational AI Agents

**Source** arXiv 2604.19771 · 2026-03-27 · [original](https://arxiv.org/abs/2604.19771) · Parshva Daftari, Khush Patel, Shreyas Kapale, Jithin George, Siva Surendira (**Lyzr Research** — vendor paper for a commercial product)
**Difficulty** L2 · **Verdict** CORE

## Abstract

LLM agents have no persistent memory, so conversations reset every session and personalization over time is impossible. **Lyzr Cognis** is a unified memory architecture that solves this with a multi-stage retrieval pipeline. A dual-store backend combines OpenSearch BM25 keyword matching and Matryoshka vector similarity search via Reciprocal Rank Fusion. A context-aware ingestion pipeline retrieves existing memory before new extraction, enabling intelligent version tracking, and preserves the full memory history while maintaining store consistency. Temporal boosting improves time-sensitive queries, and a BGE-2 cross-encoder reranker refines final quality. It achieves **SOTA performance** on two independent benchmarks, LoCoMo and LongMemEval. Open-source and in production deployment.

⚠️ **"Across 8 answer-generation models" applies to LongMemEval only.** LoCoMo is run against **11 baselines with GPT-4** as the single answer generator; the 8-model sweep (Claude Opus/Sonnet/Haiku 4.5–4.6, GPT-5, GPT-5-mini, GPT-4.1, GPT-4o, Gemini 3 Flash) is the LongMemEval experiment.

⚠️ **SOTA is not universal.** On LoCoMo **Multi-Hop LLM-Judge, Cognis (51.04) trails Mem0 (51.15)** — the paper's own Δ row prints "–" for that cell. On LongMemEval **SS-Assistant, SuperMemory still leads at 96.4%** versus Cognis at 71.4% (GPT-4o) to 92.9% (Claude Opus 4.6).

**Two structural pieces the summary omitted**: a **memory taxonomy** of **15 semantic categories** (personal details, professional, health, …) and **2 persistence scopes** — `USER` (cross-session) and `CONTEXT` (session-specific); and **dual-dimension Matryoshka embeddings at 768D + 256D** enabling two-stage semantic search.

## Progression
- **next** [DeferMem: Query-Time Evidence Distillation via Reinforcement Learning for Long-Term Memory QA](260522_Paper_DeferMem_Query_Time_Evidence_Distillation_RL_Long_Term_Memory_QA.md) · 260522
- **peer** [DMF: A Deterministic Memory Framework for Conversational AI Agents](260602_Paper_DMF_Deterministic_Memory_Framework_For_Conversational_AI_Agents.md) · 260602 · [Less Context, More Accuracy: A Bi-Temporal Memory Engine for LLM Agents Where a Lean Retrieved Context Beats the Full History](260605_Paper_Less_Context_More_Accuracy_Bi_Temporal_Memory_Engine_For_LLM_Agents.md) · 260605

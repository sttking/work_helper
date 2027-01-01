# Structured Prompt Language: Declarative Context Management for LLMs

**Source** arXiv · 2026-02-23 · [original](https://arxiv.org/abs/2602.21257) · Wen G. Gong
**Difficulty** L3 · **Verdict** CORE

## Abstract
Treating the LLM as a **generative knowledge base**, this paper proposes **SPL (Structured Prompt Language)**, a SQL-inspired declarative language. It builds in `WITH BUDGET/LIMIT` token management, an automatic query optimizer, and an `EXPLAIN ANALYZE` transparency mechanism, and integrates RAG and persistent memory into a declarative structure. It presents 5 extensions: (1) multilingual NL→SPL conversion, (2) mixture-of-models routing, (3) logical chunking of documents that exceed the context window, (4) declarative agent orchestration (provider fallback), (5) parallel multi-model benchmarking. It **reduces prompt boilerplate by 65% on average** and surfaces a **68x cost spread across model tiers as a pre-execution signal** (i.e. the optimizer exposes the tier-cost gap *before* the call, not as a post-hoc measurement). The agentic-pipeline layer is named **SPL-flow** (provider fallback for resilient pipelines), and logical chunking is expressed through **CTE syntax**, which the paper argues reduces attention cost from **O(N²) to O(N²/k)** for k chunks. The paper is a large artifact: **44 pages, 6 figures, 14 tables, 15 code listings**.

## Progression
- **prev** [DSPy: Compiling Declarative Language Model Calls](../agent_engineering/231005_DSPy_Compiling_Declarative_Language_Model_Calls.md) · 231005
- **prev** [PAACE: A Plan-Aware Automated Agent Context Engineering Framework](251218_PAACE_Plan_Aware_Automated_Agent_Context_Engineering.md) · 251218
- **prev** [Structured Context Engineering for File-Native Agentic Systems](260205_Structured_Context_Engineering_File_Native_Agentic_Systems.md) · 260205 — SPL language-level declarative abstraction extends Structured CE format/structure comparison (diff-table linkify)
- **next** [Context Engineering: A Practitioner Methodology for Structured Human-AI Collaboration](260405_Context_Engineering_Practitioner_Methodology_Structured_Human_AI_Collaboration.md) · 260405

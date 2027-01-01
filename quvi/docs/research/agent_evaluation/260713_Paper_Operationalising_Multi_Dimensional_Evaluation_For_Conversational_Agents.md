# Operationalising Multi-Dimensional Evaluation for Conversational Agents: A Scalable, Governed Pipeline with Selective Re-evaluation and Model Benchmarking

**Source** arXiv preprint (cs.AI) · 2026-07-13 · [original](https://arxiv.org/abs/2607.12085) · Niranjan Kumar M, Balaji Nagarajan, Karthik Nair, Faysal Satter, Nithin Surendran (affiliations not listed on the arXiv abstract page)
**Difficulty** L2 · **Verdict** KEEP

## Abstract

Evaluating retail conversational agents requires methods **beyond lexical-overlap metrics** to assess intent alignment, factuality, helpfulness, clarity, tone, and overall response quality. LLM-as-a-judge provides a scalable alternative to human evaluation, but **production deployment** introduces its own challenges — governance, reproducibility, cost, schema consistency, traceability, and reliability. The paper presents **GenAI Evaluation**, a governed, configuration-driven pipeline for large-scale evaluation of retail conversational systems. It processes production chatbot logs through **normalization → sharding → asynchronous execution → schema-constrained LLM scoring**, evaluating helpfulness, truthfulness, clarity, tone alignment, and translation-specific dimensions. **Selective re-evaluation** reprocesses only incomplete, malformed, or schema-invalid records, while schema locking, versioned configurations, validation logs, and record-level provenance provide auditability. The framework runs at **~50,000 records/day** and has evaluated **>2 million interactions**; validation on **12,980 stratified-random human-labeled records** (four trained annotators, across 14 intents / 156 sub-intents / 18 major domains / 129 sub-domains) achieved a **macro F1 of 0.93** and **89% human-acceptability accuracy for translation**.

## Progression
- **prev** [AgentPulse: A Continuous Multi-Signal Framework for Evaluating AI Agents in Deployment](260427_AgentPulse_Continuous_Multi_Signal_Framework_Evaluating_AI_Agents_Deployment.md) · 260427 — continuous multi-signal deployment eval; replaces signal with schema-constrained judge scores
- **prev** [Towards a Unified Multi-Dimensional Evaluator for Text Generation](221013_Paper_UniEval_Unified_Multi_Dimensional_Evaluator_Text_Generation.md) · 221013 — what-to-score ancestor; this operationalises it as governed prod infra

# EARS: Explanatory Abstention for Reliable Sub-Agent Modeling in Large-scale Multi-Agent Systems

**Source** arXiv preprint · 2026-06-17 · [original](https://arxiv.org/abs/2606.18668) · Shuang Xie, Yunan Lu (also **Columbia**), Han Li, Lingyun Wang (corresponding) — **Shopify**
**Difficulty** L2 · **Verdict** KEEP

## Abstract
In large enterprises, centralized multi-agent systems (MAS) — where a coordinator delegates user requests to lightweight domain-specialized sub-agents — are increasingly common. This architecture improves modularity, scalability, and cost efficiency, but reliability depends not only on accurate routing but also on the sub-agent's ability to calibrate its responses to the limits of its own capability. Sub-agents built on top of small fine-tuned models are especially weak at this calibration: they over-answer ambiguous, underspecified, misrouted, and unsupported requests, producing hallucinated output instead of actionable feedback. EARS (Explanatory Abstention for Reliable Sub-Agent Modeling) is a production-oriented framework that redefines a sub-agent's abstention not as a simple refusal but as **an inter-agent communication protocol that exposes an actionable failure state to the coordinator**. It curates human-agent interaction data with a calibrated LLM-as-a-Judge ensemble to produce structured abstention labels and rationales under a sub-agent failure-mode taxonomy, then uses these in sub-agent fine-tuning so that the sub-agent detects failure conditions and returns rationales for coordinator-level clarification, rerouting, and fallback. On a large production e-commerce assistant (supporting enterprise BI workflows), it raised the overall response pass rate from 68.5% to 78.9%.

## Progression
- **peer** [Trust or Abstain? A Self-Aware RAG Approach](../context_memory/260520_Paper_Trust_Or_Abstain_Self_Aware_RAG_SABER.md) · 260520 · 「Efficient Failure Management for Multi-Agent Systems with Reasoning Trace Representation」 · 260323

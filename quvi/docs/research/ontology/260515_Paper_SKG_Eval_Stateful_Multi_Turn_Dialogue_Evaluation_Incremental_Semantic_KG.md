# SKG-Eval: Stateful Evaluation of Multi-Turn Dialogue via Incremental Semantic Knowledge Graphs

**Source** arXiv preprint · 2026-05-15 · [original](https://arxiv.org/abs/2605.16650) · Avijit Shil¹, Suman Samui²
**Difficulty** L2 · **Verdict** CORE
- **Code**: not yet released — "we **will** release the full evaluation pipeline, SKG-Probe adversarial benchmark, extraction templates, preprocessing scripts, and evaluation configurations … **upon acceptance**"

## Abstract

The response quality of a multi-turn dialogue system depends not only on the current prompt but also on previously established entities, claims, and conversational commitments. This paper proposes **SKG-Eval** — a framework that evaluates dialogue by tracking dialogue state across turns with a semantic knowledge graph. It computes three metrics — **local relevance, historical consistency, and logical coherence** — to **detect long-range problems** such as contradictions and entity inconsistency. Logical coherence is assessed by a **geometric contradiction engine** that detects cross-turn conflicts "without relying on NLI models or LLM judges". The three signals are fused by a **regime-adaptive** mechanism and aggregated into a **length-invariant** session score via recency-weighted trend analysis. The framework produces an **explicit contradiction certificate** and improves correlation with human judgment relative to prior approaches, "substantially improv[ing] recall of long-range inconsistencies, particularly in extended conversations where existing evaluators degrade."

⚠️ *Hedge restored. The paper's own word is **quasi-deterministic**, not deterministic. §5.10 states the qualification precisely: the upstream semantic extraction stage "may introduce **limited variability due to LLM-based parsing**", while all downstream stages are "fully deterministic **given the extracted symbolic structure**." The earlier revision's "a graph-rule-based score without the stochasticity of an LLM-judge" overstates this — an LLM does the triple extraction (Appendix A.1 is its prompt template). What is deterministic is everything after that.*

## Progression
- **prev** [Strikingness-Aware Evaluation for Temporal Knowledge Graph Reasoning](260513_Paper_Strikingness_Aware_Evaluation_Temporal_Knowledge_Graph_Reasoning.md) · 260513

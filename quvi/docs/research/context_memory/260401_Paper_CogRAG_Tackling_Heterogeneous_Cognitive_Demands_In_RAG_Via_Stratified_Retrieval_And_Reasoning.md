# CogRAG: Tackling Heterogeneous Cognitive Demands in RAG via Stratified Retrieval and Reasoning

**Source** arXiv preprint · 2026-04-01 · [original](https://arxiv.org/abs/2604.25928) · Xudong Wang, Zilong Wang, Kui Su, Zhaoyan Ming (affiliations not listed on the arXiv abstract page)
**Difficulty** L2 · **Verdict** KEEP
- **Source access**: arXiv abstract page only (no PDF read). The cognitive-load predictor's implementation, the Bloom's-Taxonomy stratum definitions, the fact-vs-option evidence-refinement strategies, the reasoning templates, and any ablation separating retrieval stratification from reasoning stratification are **unverified**.

## Abstract

RAG pipelines push every query through **one** retrieval-and-reasoning path regardless of what the query actually demands. The paper names two consequences: **cascading errors** when a factual query is under-served on evidence, and **reasoning inconsistency** when a complex analytical query is served evidence but given no reasoning scaffold. CogRAG predicts a **cognitive load** per query — a stratum borrowed from **Bloom's Taxonomy** — and uses that single predicted variable to coordinate two things at once: an **adaptive evidence-refinement** component (fact-based or option-based strategy) and a **cognition-aligned reasoning** component (structured templates matched to the difficulty stratum). The framework is **training-free** and domain-portable. Evaluated on a dietitian licensing exam with **Qwen3-8B**, accuracy rises from **73.4% → 85.8%** on multiple-choice items and **63.3% → 80.5%** on scenario-based items.

## Progression
- **prev** [Self-RAG: Learning to Retrieve, Generate, and Critique through Self-Reflection](231017_Self_RAG_Learning_To_Retrieve_Generate_Critique.md) · 231017 — binary learned retrieve/skip gate generalized here into an ordinal per-query demand stratum
- **peer** [Ask Only When Needed: Proactive Retrieval from Memory and Skills for Experience-Driven Lifelong Learning](260422_ProactAgent_Ask_Only_When_Needed_Proactive_Retrieval.md) · 260422 · [Memory as a Controlled Process: Learned Adaptive Memory Management for LLM Agents](260715_Paper_Memory_As_A_Controlled_Process_Learned_Adaptive_Memory_Management_For_LLM_Agents.md) · 260715 · [Learning When to Remember: Risk-Sensitive Contextual Bandits for Abstention-Aware Memory Retrieval in LLM-Based Coding Agents](260430_Learning_When_to_Remember_Risk_Sensitive_Bandits_Memory_Coding_Agents.md) · 260430

# Learning When to Remember: Risk-Sensitive Contextual Bandits for Abstention-Aware Memory Retrieval in LLM-Based Coding Agents

**Source** arXiv preprint · 2026-04-30 · [original](https://arxiv.org/abs/2604.27283) · Mehmet Iscan
**Difficulty** L3 · **Verdict** CORE

## Abstract

LLM-based coding agents increasingly reuse debugging experience through external memory, but retrieved memory only helps when it is genuinely compatible with the current failure. This paper redefines memory retrieval not as plain similarity matching but as a selective, risk-sensitive control problem. RSCB-MC is a policy that selects one of three actions — retrieve, abstain, or request feedback. It uses a 16-feature contextual state and a risk-sensitive utility that penalizes unsafe memory injection more heavily than a missed opportunity. It achieves 62.5% success with 0% false positives under deterministic evaluation and 60.5% success in validation, satisfying both safety and latency simultaneously.

## Progression
- **prev** [Memory Transfer Learning: How Memories are Transferred Across Domains in Coding Agents](260415_Memory_Transfer_Learning_Memories_Transferred_Across_Domains_Coding_Agents.md) · 260415
- **next** [Memory as a Controlled Process: Learned Adaptive Memory Management for LLM Agents](260715_Paper_Memory_As_A_Controlled_Process_Learned_Adaptive_Memory_Management_For_LLM_Agents.md) · 260715 — same bandit machinery extended from one retrieve/abstain operator to the whole memory operation family
- **rival** [Memory Harnesses for Long-Running Research Agents — Stefania Druga, Sakana.ai](260812_Blog_Memory_Harnesses_For_Long_Running_Research_Agents_Stefania_Druga_Sakana.md) · 260812 — Develops the gated-recall approach as a bandit problem; here the gated arm LOST to always recalling with a ranked decisions ledger
- **peer** [When Should Memory Stay Silent: Measuring Memory-Use Boundaries in Memory-Augmented Conversational Agents](260605_Paper_When_Should_Memory_Stay_Silent_Measuring_Memory_Use_Boundaries_Conversational_Agents.md) · 260605 · [Beyond Similarity: Trustworthy Memory Search for Personal AI Agents](260605_Paper_Beyond_Similarity_Trustworthy_Memory_Search_Personal_AI_Agents.md) · 260605 · [CogRAG: Tackling Heterogeneous Cognitive Demands in RAG via Stratified Retrieval and Reasoning](260401_Paper_CogRAG_Tackling_Heterogeneous_Cognitive_Demands_In_RAG_Via_Stratified_Retrieval_And_Reasoning.md) · 260401

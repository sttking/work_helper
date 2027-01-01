# Detect, Remask, Repair: Diffusion Editing for Faithful Summarization of Evolving Contexts

**Source** arXiv preprint · 2026-06-11 · [original](https://arxiv.org/abs/2606.12807) · Hao Zou, Zachary Horvitz, Chandhru Karthick, Zhou Yu, Kathleen McKeown (Columbia University)
**Difficulty** L3 · **Verdict** CORE

## Abstract

A summary of a real-world event can become stale as the context changes and new information arrives. Existing approaches do a full regeneration of the entire summary, but this discards the previous draft, makes the changes unclear, and is needlessly expensive when only some claims are unsupported. This paper studies **localized faithfulness repair** — identifying and fixing only the outdated spans in an existing summary while preserving supported content. The proposed framework **DETECT-REMASK-REPAIR** uses a masked diffusion language model to detect outdated regions, remask them, and then repair them. For evaluation it introduces **StreamSum**, a synthetic event-timeline benchmark, and on DialogSum and StreamSum experiments it shows that localized diffusion repair is an alternative that controllably tunes the tradeoff among faithfulness, speed, and preservation.

## Progression
- **peer** [Stress Testing Factual Consistency Metrics for Long-Document Summarization](251110_Paper_Stress_Testing_Factual_Consistency_Metrics_Long_Document_Summarization.md) · 251110 · [Multi-round, Chain-of-thought Post-editing for Unfaithful Summaries](250120_Paper_Multi_Round_Chain_Of_Thought_Post_Editing_For_Unfaithful_Summaries.md) · 250120 · [Continuous Monitoring of Large-Scale Generative AI via Deterministic Knowledge Graph Structures](250904_Paper_Continuous_Monitoring_Of_Large_Scale_Generative_AI_Via_Deterministic_Knowledge_Graph_Structures.md) · 250904
- **see also** [MiniCheck: Efficient Fact-Checking of LLMs on Grounding Documents](240416_Paper_MiniCheck_Efficient_Fact_Checking_LLMs_On_Grounding_Documents.md) · 240416 · [SummExecEdit: A Factual Consistency Benchmark in Summarization with Executable Edits](241217_Paper_SummExecEdit_Factual_Consistency_Benchmark_Summarization_Executable_Edits.md) · 241217

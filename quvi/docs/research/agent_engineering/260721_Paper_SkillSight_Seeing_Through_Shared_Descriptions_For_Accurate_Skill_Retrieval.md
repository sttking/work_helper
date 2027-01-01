# SkillSight: Seeing Through Shared Descriptions for Accurate Skill Retrieval

**Source** arXiv preprint · 2026-07-21 · [original](https://arxiv.org/abs/2607.18785) · Jinying Xiao, Bin Ji, Shasha Li, Xiaodong Liu, Ma Jun, Jiacheng Jie, Chao Wang, Nyima Tashi, Jie Yu
**Difficulty** L2 · **Verdict** CORE

## Abstract
As agents gain large skill libraries, retrieving the right skill becomes the bottleneck — and SkillSight locates the failure in a place no prior work does: **the description text distribution itself**. Skill descriptions share heavy boilerplate ("This skill allows the agent to…"), and that shared background **systematically inflates dense relevance scores**, induces a pronounced **energy gap** between queries and skill documents, and obscures the task-relevant signal. SkillSight is a **training-free** retrieval framework that calibrates the shared background in both semantic and lexical spaces: **Semantic Background Calibration** estimates a background subspace from generic (**low**-IDF, i.e. corpus-frequent) tokens and subtracts the similarity it induces, while **Lexical Evidence Calibration** downweights shared background tokens to recover discriminative token-level evidence. On SRA-Bench and SkillBench-Supp it improves Recall@10 by **up to 20.21 points** over the base dense retriever, achieves the best end-to-end performance across three agent models (up to **+4.97 points** over LLM Selection), and is **up to 1,248× faster** than a Dense+Reranker baseline.

## Progression
- **prev** [Outcome-Aware Tool Selection for Semantic Routers: Latency-Constrained Learning Without LLM Inference](260313_Outcome_Aware_Tool_Selection_For_Semantic_Routers.md) · 260313
- **prev** [Library Drift: Diagnosing and Fixing a Silent Failure Mode in Self-Evolving LLM Skill Libraries](260520_Paper_Library_Drift_Diagnosing_Fixing_Silent_Failure_Mode_Self_Evolving_LLM_Skill_Libraries.md) · 260520
- **prev** [Declarative Skills for AI Agents in Knowledge-Grounded Tool-Use Workflows](260605_Paper_Declarative_Skills_For_AI_Agents_In_Knowledge_Grounded_Tool_Use_Workflows.md) · 260605
- **peer** [DOCSCHISEL: Adaptive Tool Documentation Optimization Framework for LLM Agents](260810_Paper_DocsChisel_Adaptive_Tool_Documentation_Optimization_Framework_For_LLM_Agents.md) · 260810
- **see also** [Separate Field Scoring Protects Unused Tools When Agents Pool Tool-Use Experience](261022_Paper_Separate_Field_Scoring_Protects_Unused_Tools_When_Agents_Pool_Tool_Use_Experience.md) · 261022

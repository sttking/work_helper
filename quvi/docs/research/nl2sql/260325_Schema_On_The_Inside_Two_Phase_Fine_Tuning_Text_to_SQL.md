# Schema on the Inside: A Two-Phase Fine-Tuning Method for High-Efficiency Text-to-SQL at Scale

**Source** arXiv preprint · 2026-03-25 · [original](https://arxiv.org/abs/2603.24023) · Chinmay Soni*, Shivam Chourasia*, Gaurav Kumar*, Hitesh Kapoor — **Sporta Technologies Private Limited (Dream11), Mumbai, India** (@dream11.com; a first-party industry report, not an academic study)
**Difficulty** L2 · **Verdict** CORE

## Abstract

When applying large LLM APIs to text-to-SQL, large prompts containing schema information sharply increase token cost and latency, hindering production deployment. Where [«Is Long Context All You Need?» (250121)](250121_Is_Long_Context_All_You_Need_NL2SQL.md) achieved BIRD 67.4% by injecting all schema/examples/documents into the prompt with Gemini 1.5 Pro's ~400K-token context, this paper takes the opposite direction — internalizing the schema into the weights to remove the prompt itself. This paper presents an 8B-parameter self-hosted model designed for CriQ (a fantasy sports platform with 250M users, a sister app of Dream11). Through two-phase supervised fine-tuning, the model internalizes the database schema to eliminate the need for long-context prompts, cutting input tokens from 17k to under 100 — a reduction of over 99%. The resulting system achieves a 98.4% execution success rate and 92.5% semantic accuracy, meaningfully exceeding prompt-engineering-based Gemini Flash 2.0 (95.6% execution, 89.4% semantic).

## Progression
- **prev** [Is Long Context All You Need? Leveraging LLM's Extended Context for NL2SQL](250121_Is_Long_Context_All_You_Need_NL2SQL.md) · 250121
- **prev** [Optimizing Small Language Models for NL2SQL via Chain-of-Thought Fine-Tuning](260324_Optimizing_SLMs_NL2SQL_CoT_Fine_Tuning.md) · 260324
- **prev** [Arctic-Text2SQL-R1: Simple Rewards, Strong Reasoning in Text-to-SQL](250522_Arctic_Text2SQL_R1_Simple_Rewards_Strong_Reasoning.md) · 250522 — both find the initialization/backbone choice dominates the recipe choice (link inherited from the merged 250529 blog entry)
- **peer** [Rethinking Chain-of-Thought Supervision in Cross-Domain Text-to-SQL](260718_Paper_Rethinking_Chain_Of_Thought_Supervision_Cross_Domain_Text_To_SQL.md) · 260718

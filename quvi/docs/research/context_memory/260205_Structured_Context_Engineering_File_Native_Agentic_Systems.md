# Structured Context Engineering for File-Native Agentic Systems: Evaluating Schema Accuracy, Format Effectiveness, and Multi-File Navigation at Scale

**Source** arXiv · 2026-02-05 · [original](https://arxiv.org/abs/2602.05447) · Damon McMillan
**Difficulty** L3 · **Verdict** CORE
- **Source access**: abstract only (ar5iv 307-redirects to /abs) — headline numbers confirmed, but the p-values, chi-squared and the paper's 10 tables are unverified.

## Abstract
This study systematically analyzes how LLM agents receive structured data through a programming interface. Using SQL generation as the test case, it runs **9,649** experiments across 11 models, 4 formats (YAML, Markdown, JSON, Token-Oriented Object Notation [TOON]), and schemas ranging from 10 to 10,000 tables. Its key findings: file-based retrieval yields a +2.7% accuracy gain on frontier models but shows mixed results on open-source models (-7.7%); format choice makes no significant overall difference (p=0.484); and a 21 percentage point gap between model tiers is the single largest determinant of performance. File-native agents successfully navigate a 10,000-table schema through domain partitioning.

## Progression
- **prev** [MCE: Meta Context Engineering via Agentic Skill Evolution](260121_MCE_Meta_Context_Engineering_Via_Agentic_Skill_Evolution.md) · 260121
- **next** [SPL: Structured Prompt Language for Declarative Context Management](260223_SPL_Structured_Prompt_Language_Declarative_Context_Management.md) · 260223 — SPL language-level declarative abstraction extends Structured CE format/structure comparison (diff-table linkify)
- **rival** [Table Serialization Determines Which Relations Language Models Preserve](261017_Paper_Table_Serialization_Determines_Which_Relations_Language_Models_Preserve.md) · 261017 — reports no significant overall format effect (p=0.484) on schema-to-SQL across 11 models; this reports a large format effect whose sign flips with table shape
- **peer** [Output Format x Model Identity: Interaction Effects in Single-Round Coding Agent Performance](../agent_evaluation/260723_Paper_Output_Format_X_Model_Identity_Interaction_Effects_In_Single_Round_Coding_Agent_Performance.md) · 260723

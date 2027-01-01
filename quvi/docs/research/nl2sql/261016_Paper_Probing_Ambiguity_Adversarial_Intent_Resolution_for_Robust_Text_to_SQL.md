# Probing Ambiguity: Adversarial Intent Resolution for Robust Text-to-SQL

**Source** arXiv preprint · 2026-10-16 · [original](https://arxiv.org/abs/2610.24248) · Youbing Yin, Xujun Peng, Muhammad S. Uddin, Erin Babinsky, Daben Liu, Anoop Kumar (Capital One)
**Difficulty** L2 · **Verdict** KEEP

## Abstract

Text-to-SQL systems typically assume one correct SQL per question, but many questions admit several valid interpretations with distinct outputs. Adversarial Intent Resolution (AIR) is a multi-agent framework that probes and resolves such ambiguity without task-specific training: it constructs competing interpretations, verifies through SQL execution that they produce genuinely different results, and generates clarification questions grounded in the observed data differences. On AMBROSIA under schema-only context (a setting where exposing the full database is infeasible) AIR beats the RL-trained IntentRL on all metrics (F1 0.679 vs. 0.618), and loses about 7% without the full database versus about 20% for IntentRL. On AmbiQT, where ambiguity comes from schema design, AIR reaches higher F1 under both context settings without benchmark-specific adaptation.

## Progression
- **prev** [Efficient Ambiguity Resolution via Information-Guided Clarification for Text-to-SQL](260922_Paper_Efficient_Ambiguity_Resolution_Via_Information_Guided_Clarification_For_Text_To_SQL.md) · 260922 — same resolution thread: clarification questions grounded in execution-observed differences between competing interpretations
- **prev** [ARCS: Towards Precise Text-to-SQL via Structured Disambiguation](261007_Paper_ARCS_Towards_Precise_Text_To_SQL_Via_Structured_Disambiguation.md) · 261007 — competing-interpretation construction and clarification, evaluated on AMBROSIA/AmbiQT rather than ARCS's naturally-occurring data
- **next** [Bridge: Database-Grounded Interactive Disambiguation for Text-to-SQL](261113_Paper_Bridge_Database_Grounded_Interactive_Disambiguation_For_Text_To_SQL.md) · 261113 — resolution thread: AIR confirms competing interpretations by execution; Bridge retrieves alternative columns and values from an offline graph and index anchored on the previous SQL
- **next** [AskWise: Execution-Guided Clarification of Intent and Data in Text-to-SQL](261120_Paper_AskWise_Execution_Guided_Clarification_Of_Intent_And_Data_In_Text_To_SQL.md) · 261120 — AIR asks only after execution shows competing interpretations return different results; AskWise makes that a relevance witness (two surviving worlds differing in one choice alone, with different answers) and adds the stored data as a second uncertain dimension

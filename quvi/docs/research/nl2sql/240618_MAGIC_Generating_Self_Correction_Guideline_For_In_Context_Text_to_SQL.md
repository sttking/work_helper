# MAGIC: Generating Self-Correction Guideline for In-Context Text-to-SQL

**Source** AAAI 2025 · 2024-06-18 · [original](https://arxiv.org/abs/2406.12692) · Arian Askari (**Leiden University**), Christian Poelitz, Xinye Tang (**Microsoft**)
**Difficulty** L2 · **Verdict** CORE

## Abstract

Existing Text-to-SQL self-correction methods rely on correction guidelines manually written by human experts, which limits scalability and generalization.
**It brings the paradigm of [Self-Debugging(230405)](230405_Self_Debugging_Teaching_LLMs_To_Self_Debug.md) — having the LLM debug its own code in a rubber-duck manner — into ICL, developing it into a multi-agent framework that automatically generates and improves self-correction guidelines from failure cases.**
**MAGIC** is a multi-agent framework in which three specialized agents (manager, correction, feedback) **automatically generate and iteratively improve self-correction guidelines** based on the LLM's failure cases on the training set. The automatically generated guidelines outperform human-written ones and also improve the interpretability of LLM correction. Being applicable as a plug-in to existing ICL-based Text-to-SQL methods, it has high generality.

## Progression

This paper is the *guideline-based ICL* stage of the **NL-Self-Correction** progression — after Self-Debugging introduced rubber-duck reflection, MAGIC generalizes that reflection into *reusable guidelines*. Same-line peers:
- [Self-Debugging (230405)](230405_Self_Debugging_Teaching_LLMs_To_Self_Debug.md) — origin
- [ORANGE (251102)](251102_ORANGE_Online_Reflection_And_Generation_With_Domain_Knowledge.md) — online reflection + domain knowledge accumulation
- [Reflective Reasoning (260110)](260110_Reflective_Reasoning_SQL_Generation.md) — makes reflection explicit in the reasoning trace

- **prev** [Teaching Large Language Models to Self-Debug](230405_Self_Debugging_Teaching_LLMs_To_Self_Debug.md) · 230411
- **prev** [DIN-SQL: Decomposed In-Context Learning of Text-to-SQL with Self-Correction](230421_DIN_SQL_Decomposed_In_Context_Learning_Text_to_SQL.md) · 230421 — MAGIC auto-generates the self-correction guideline DIN-SQL hand-designed as a fixed prompt
- **prev** [MAC-SQL: A Multi-Agent Collaborative Framework for Text-to-SQL](231218_MAC_SQL_Multi_Agent_Collaborative_Text_to_SQL.md) · 231218 — mechanical: MAGIC body links MAC-SQL in prose
- **next** [TAHOE: Text-to-SQL with Automated Hint Optimization from Experience](260610_Paper_TAHOE_Text_To_SQL_With_Automated_Hint_Optimization_From_Experience.md) · 260610 — The archetype of auto-generating guidelines from failures — TAHOE makes the guidelines an explicit Hint Bank data store
- **next** [ORANGE: Online Reflection and Generation with Domain Knowledge for Text-to-SQL](251102_ORANGE_Online_Reflection_And_Generation_With_Domain_Knowledge.md) · 251102
- **next** [Reflective Reasoning for SQL Generation](260110_Reflective_Reasoning_SQL_Generation.md) · 260110
- **next** [Memo-SQL: Structured Decomposition and Experience-Driven Self-Correction for Training-Free NL2SQL](260115_Memo_SQL_Structured_Decomposition_And_Experience_Driven_Self_Correction.md) · 260115 — Memo-SQL retrieves individual error-fix cases from dynamic memory where MAGIC generalized reusable correction rules
- **next** [ReSQL: Self-Improving Framework for Reasoning-Aware Text-to-SQL Dataset Generation](260702_Paper_ReSQL_Self_Improving_Framework_For_Reasoning_Aware_Text_To_SQL_Dataset_Generation.md) · 260702 — direct baseline; MAGIC distills failures into rules, ReSQL keeps them as per-error reasoning traces for fine-tuning and retrieval
- **peer** [ZAS-SQL: Distilling Rules from Failures for Zero-Shot Text-to-SQL](260606_Paper_ZAS_SQL_Distilling_Rules_From_Failures_For_Zero_Shot_Text_To_SQL.md) · 260606

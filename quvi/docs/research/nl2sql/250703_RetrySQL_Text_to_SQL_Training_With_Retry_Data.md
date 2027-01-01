# RetrySQL: text-to-SQL training with retry data for self-correcting query generation

**Source** AAAI 2026 · 2025-07-03 · [original](https://arxiv.org/abs/2507.02529) · Alicja Rączkowska, Riccardo Belluzzo, Piotr Zieliński, Joanna Baran, Paweł Olszewski
**Difficulty** L3 · **Verdict** CORE

## Abstract

A novel approach that generates "retry data" containing error-correction patterns by deliberately **corrupting** correct reasoning steps, thereby teaching the model a **self-correction** ability.
**Where [Self-Debugging (230405)](230405_Self_Debugging_Teaching_LLMs_To_Self_Debug.md) established the self-correction paradigm at *inference* time (the model reads execution feedback and repairs its own SQL in-context), RetrySQL moves the same loop to *training* time — the error→recovery pattern is baked into the weights via corrupted reasoning traces, so a 1.5B model self-corrects with no feedback channel, no RL, and no agent pipeline.**
After synthesizing SQL-execution-order-based reasoning steps with GPT-4o, it probabilistically inserts a wrong step and places the correct step after a `[BACK]` token. On OpenCoder 1.5B it improves BIRD dev overall accuracy by +4pp and hard problems by +3.86pp. Full-parameter pre-training outperforms LoRA, and a 133× smaller model competes with GPT-4o-mini.

## Progression
- **prev** [Teaching Large Language Models to Self-Debug](230405_Self_Debugging_Teaching_LLMs_To_Self_Debug.md) · 230411 — NL-Self-Correction: inference-time rubber-duck repair internalized into training via corrupted traces + [BACK] token
- **prev** [CSC-SQL: Corrective Self-Consistency in Text-to-SQL via RL](250513_CSC_SQL_Corrective_Self_Consistency_Via_RL.md) · 250513 — RetrySQL differentiation table: inference-time corrective self-consistency vs training-time internalization
- **prev** [OmniSQL: Synthesizing High-quality Text-to-SQL Data at Scale](250304_OmniSQL_Synthesizing_Text_to_SQL_Data_At_Scale.md) · 250304 — clean SynSQL-2.5M synthesis vs deliberate error insertion for robustness
- **next** [Knowledge Distillation with Structured Chain-of-Thought for Text-to-SQL (Struct-SQL)](251218_Struct_SQL_Knowledge_Distillation_Structured_CoT_Text_to_SQL.md) · 251218
- **next** [ErrorLLM: Modeling SQL Errors for Text-to-SQL Refinement](260304_ErrorLLM_Modeling_SQL_Errors_For_Text_to_SQL_Refinement.md) · 260304 — ErrorLLM models error tokens explicitly; RetrySQL encodes error-correction into the training data
- **next** [SQL-of-Thought: Multi-agentic Text-to-SQL with Guided Error Correction](250830_SQL_of_Thought_Multi_agentic_Text_to_SQL.md) · 250830 — 6-agent error-taxonomy correction vs single self-correcting model
- **next** [SLM-SQL: An Exploration of Small Language Models for Text-to-SQL](250730_SLM_SQL_Exploration_Small_Language_Models_Text_to_SQL.md) · 250730
- **next** [ReSQL: Self-Improving Framework for Reasoning-Aware Text-to-SQL Dataset Generation](260702_Paper_ReSQL_Self_Improving_Framework_For_Reasoning_Aware_Text_To_SQL_Dataset_Generation.md) · 260702 — ReSQL replaces RetrySQL's synthetic corruptions with the model's own execution errors, each paired with an explained repair

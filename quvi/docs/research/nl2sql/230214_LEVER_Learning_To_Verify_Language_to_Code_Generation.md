# LEVER: Learning to Verify Language-to-Code Generation with Execution

**Source** ICML 2023 · 2023-02-16 · [original](https://arxiv.org/abs/2302.08468) · Ansong Ni, Srini Iyer, Dragomir Radev, Ves Stoyanov, Wen-tau Yih, Sida I. Wang, Xi Victoria Lin (Yale University, Meta AI) — v1 2023-02-16, **last revised v3 2023-09-01** (verified against **v3**)
**Difficulty** L3 · **Verdict** CORE

## Abstract

A paper proposing a paradigm of **verifying and reranking generated outputs with a learned verifier** in LLM-based code generation. Prior approaches relied on test-case-based pruning or execution-result heuristics, but securing test cases is difficult and heuristics fail to capture the semantic characteristics of execution results. LEVER trains a verifier that takes three inputs — (NL query, generated code, execution result) — and predicts whether the output is correct, then combines the verification score with the LLM generation probability and marginalizes over programs that share the same execution result to select the final candidate. It achieves a **4.6%–10.9% improvement** over code-davinci-002 (Codex) and records SOTA on all four datasets: Table QA (Spider, [WikiTableQuestions (150800)](150800_WikiTableQuestions_Compositional_Semantic_Parsing_Semi_Structured_Tables.md)), Math QA (GSM8k), and Python programming (MBPP).

## Progression
- **prev** [Compositional Semantic Parsing on Semi-Structured Tables](150800_WikiTableQuestions_Compositional_Semantic_Parsing_Semi_Structured_Tables.md) · 150803
- **next** [CHASE-SQL: Multi-Path Reasoning and Preference Optimized Candidate Selection in Text-to-SQL](241002_CHASE_SQL_Multi_Path_Reasoning_Preference_Selection.md) · 241002
- **next** [GradeSQL: Test-Time Inference with Outcome Reward Models for Text-to-SQL Generation](250901_GradeSQL_Test_Time_Inference_Outcome_Reward_Models.md) · 250901
- **next** [Teaching Large Language Models to Self-Debug](230405_Self_Debugging_Teaching_LLMs_To_Self_Debug.md) · 230411

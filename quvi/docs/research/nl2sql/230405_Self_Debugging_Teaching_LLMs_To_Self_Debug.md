# Teaching Large Language Models to Self-Debug

**Source** ICLR 2024 · 2023-04-11 · [original](https://arxiv.org/abs/2304.05128) · Xinyun Chen, Maxwell Lin, Nathanael Schärli, Denny Zhou (Google DeepMind)
**Difficulty** L2 · **Verdict** CORE

## Abstract

The first paper to systematically demonstrate that LLMs can debug their own generated code (including SQL) by themselves. The core idea is **rubber duck debugging** — by having the model explain the code in natural language, the LLM can discover and fix errors on its own, without human feedback or error messages. Going one step beyond [LEVER (230214)](230214_LEVER_Learning_To_Verify_Language_to_Code_Generation.md), which proposed execution-result-based candidate reranking with a learned verifier, it presents the rubber-duck debugging paradigm in which the LLM directly interprets execution feedback to fix its own errors. Self-Debugging proposes three strategies: (1) Simple feedback (provide execution results only), (2) Explanation-based (debug after generating a code explanation), (3) Unit test-based (debug after generating and running tests). It improved accuracy on the hardest-difficulty problems of the Spider benchmark by ~9%, and achieved up to 12% improvement on TransCoder and MBPP. As the foundational paper that established the self-correction paradigm of NL2SQL, it directly influenced subsequent work such as RetrySQL, CSC-SQL, ErrorLLM, SHARE, and [MAGIC (240618)](240618_MAGIC_Generating_Self_Correction_Guideline_For_In_Context_Text_to_SQL.md).

## Progression

This paper is the origin of the **NL-Self-Correction (evolution of the SQL self-correction paradigm)** progression — establishing the paradigm of an LLM debugging its own SQL. Same-line peer successors:
- [MAGIC (240618)](240618_MAGIC_Generating_Self_Correction_Guideline_For_In_Context_Text_to_SQL.md) — injects auto-generated self-correction guidelines into ICL
- [ORANGE (251102)](251102_ORANGE_Online_Reflection_And_Generation_With_Domain_Knowledge.md) — online reflection + domain-knowledge accumulation
- [Reflective Reasoning (260110)](260110_Reflective_Reasoning_SQL_Generation.md) — makes reflection explicit in the reasoning trace

- **prev** [LEVER: Learning to Verify Language-to-Code Generation with Execution](230214_LEVER_Learning_To_Verify_Language_to_Code_Generation.md) · 230216
- **next** [C3: Zero-shot Text-to-SQL with ChatGPT](230714_C3_Zero_Shot_Text_to_SQL_With_ChatGPT.md) · 230714
- **next** [MAGIC: Generating Self-Correction Guideline for In-Context Text-to-SQL](240618_MAGIC_Generating_Self_Correction_Guideline_For_In_Context_Text_to_SQL.md) · 240618
- **next** [NL2SQL-BUGs: A Benchmark for Detecting Semantic Errors](250315_NL2SQL_BUGs_Semantic_Error_Benchmark.md) · 250315
- **next** [CSC-SQL: Corrective Self-Consistency in Text-to-SQL via RL](250513_CSC_SQL_Corrective_Self_Consistency_Via_RL.md) · 250513
- **next** [ORANGE: Online Reflection and Generation with Domain Knowledge for Text-to-SQL](251102_ORANGE_Online_Reflection_And_Generation_With_Domain_Knowledge.md) · 251102
- **next** [Reflective Reasoning for SQL Generation](260110_Reflective_Reasoning_SQL_Generation.md) · 260110
- **next** [ErrorLLM: Modeling SQL Errors for Text-to-SQL Refinement](260304_ErrorLLM_Modeling_SQL_Errors_For_Text_to_SQL_Refinement.md) · 260304
- **next** [RetrySQL: text-to-SQL training with retry data for self-correcting query generation](250703_RetrySQL_Text_to_SQL_Training_With_Retry_Data.md) · 250703 — NL-Self-Correction: inference-time rubber-duck repair internalized into training via corrupted traces + [BACK] token
- **next** [ReSQL: Self-Improving Framework for Reasoning-Aware Text-to-SQL Dataset Generation](260702_Paper_ReSQL_Self_Improving_Framework_For_Reasoning_Aware_Text_To_SQL_Dataset_Generation.md) · 260702 — direct baseline; ReSQL internalizes the explain-then-fix loop into weights for models too small to run it in-context

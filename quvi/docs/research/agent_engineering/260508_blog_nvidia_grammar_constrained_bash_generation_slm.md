# Improving Bash Generation in Small Language Models with Grammar-Constrained Decoding

**Source** NVIDIA Developer Blog · 2026-05-08 · [original](https://developer.nvidia.com/blog/improving-bash-generation-in-small-language-models-with-grammar-constrained-decoding/) · Joseph Lucas (NVIDIA AI Red Team)
**Difficulty** L3 · **Verdict** CORE

## Summary

- NVIDIA's AI Red Team ports PICARD-style grammar-constrained decoding from SQL to Bash, lifting the average pass rate across 13 small models × 299 tasks from 62.5% to 75.2%.
- The gain runs inversely to model strength — Qwen3-0.6B jumps +42.5pt — and concentrates in the flag-heavy tiers, while multiline shell constructs move −0.4pt.
- The stack is `grammargen` emitting a Lark grammar, `llama.cpp` + `llguidance` masking violating logits, `tree-sitter-bash` validation, and native retry; 676 fixes cost 181 regressions.

## Progression
This post can be seen as a case of moving the SQL constrained-decoding paradigm of the [PICARD: Parsing Incrementally for Constrained Auto-Regressive Decoding from Language Models](../nl2sql/210910_PICARD_Constrained_Auto_Regressive_Decoding.md) lineage to the problem of **an agent's tool-call command reliability**. If [NVIDIA Data Flywheel — Agent Distillation (250611)](../model_training/250611_blog_nvidia_data_flywheel_agent_distillation.md), which addressed SLM agent reliability itself, is the axis that improved cost·performance via distillation, this post is the complementary axis that raised the same SLM's reliability via a **hard constraint at decoding time**. In focusing on command-level reliability, it operates at a different layer from the flow of 「Agent pull requests are everywhere (260507)」, which dealt with PR review and agent collaboration, filling the lower layer of a sub-agent's single tool-call stability.

- **prev** [Spider 2.0: Evaluating Language Models on Real-World Enterprise Text-to-SQL Workflows](../nl2sql/241112_Spider_2_Evaluating_Real_World_Enterprise_Text_to_SQL.md) · 241112
- **prev** [Build Efficient AI Agents Through Model Distillation With the NVIDIA Data Flywheel Blueprint](../model_training/250611_blog_nvidia_data_flywheel_agent_distillation.md) · 250611
- **prev** [PICARD: Parsing Incrementally for Constrained Auto-Regressive Decoding from Language Models](../nl2sql/210910_PICARD_Constrained_Auto_Regressive_Decoding.md) · 210910
- **peer** [Cross-Dialect Generalization Without Retraining: Benchmarks and Evaluation of Schema-Derived Constrained Decoding for MLIR](../nl2sql/260514_Paper_Cross_Dialect_Generalization_Without_Retraining_Schema_Derived_Constrained_Decoding_For_MLIR.md) · 260514

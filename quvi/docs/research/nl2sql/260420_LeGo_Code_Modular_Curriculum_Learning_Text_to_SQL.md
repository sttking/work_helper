# LeGo-Code: Can Modular Curriculum Learning Advance Complex Code Generation? Insights from Text-to-SQL

**Source** arXiv preprint · 2026-04-20 · [original](https://arxiv.org/abs/2604.18254) · Salmane Chafik, Saad Ezzini, Ismail Berrada
**Difficulty** L2 · **Verdict** CORE

## Abstract

Code-oriented LLMs are demonstrating an ability to translate natural language into executable code, but performance still degrades on complex nested statements, multiple joins, and noisy real-world DB schemas. This paper investigates whether **curriculum learning** can improve Text-to-SQL performance. It finds that a naive curriculum that simply sorts training samples by complexity fails to surpass standard fine-tuning because of **catastrophic forgetting**, and to overcome this it proposes a **Modular Adapter Composition (MAC)** strategy. By training a per-tier adapter sequentially, it builds a composable "Lego block" architecture and achieves performance gains on the Spider and BIRD benchmarks.

## Progression
- **prev** [Knowledge Distillation with Structured Chain-of-Thought for Text-to-SQL (Struct-SQL)](251218_Struct_SQL_Knowledge_Distillation_Structured_CoT_Text_to_SQL.md) · 251218

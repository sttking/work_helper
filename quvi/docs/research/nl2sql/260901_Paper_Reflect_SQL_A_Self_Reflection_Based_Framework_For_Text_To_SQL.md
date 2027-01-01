# Reflect-SQL: A Self-Reflection Based Framework for Text-to-SQL

**Source** PAKDD 2026 Workshops · 2026-09-01 · [original](https://arxiv.org/abs/2609.02944) · Anupreksha Jain, Manish Shrivastava
**Difficulty** L2 · **Verdict** KEEP

## Abstract

Reflect-SQL attributes the gap between Text-to-SQL demos and enterprise adoption to three systemic failures — obscure and large schemas, retrieval that misses the relevant tables and columns because schemas are structured and user questions vague, and generation of syntactically or logically flawed SQL for want of validation and correction. Instead of a single-pass attempt it runs multi-stage self-reflection with an LLM-as-a-judge scoring mechanism inside interconnected feedback loops: a retrieval loop that refines the user's natural language query, a synthesis loop that validates and corrects the SQL, and an entailment loop that optimizes the end-to-end process while continuously enriching the knowledge base used to make an obscure schema legible. On BIRD the framework reports 72.03% execution accuracy, which the authors present as significantly ahead of the state-of-the-art baselines they compare against.

# Extending Confidence-Based Text2Cypher with Grammar and Schema Aware Filtering

**Source** arXiv preprint · 2026-05-11 · [original](https://arxiv.org/abs/2605.10318) · Makbule Gulcin Ozsoy
**Difficulty** L2 · **Verdict** CORE

## Abstract

LLM-based Text2Cypher is promising, but most existing methods concentrate on prompting, fine-tuning, and iterative refinement while not explicitly enforcing **structural constraints** (syntactic validity, schema consistency). This paper adds a **sequential filtering process** (confidence scoring → grammar validation → schema constraint → final aggregation) to a confidence-based inference framework, applying structured constraints at test time. In experiments with two instruction-tuned models, grammar-based filtering additionally improved syntactic validity and schema-aware filtering improved execution quality, but stronger filtering showed a trade-off: it came with increased empty predictions and decreased execution coverage.

## Progression
- **prev** [LinkAlign: Scalable Schema Linking for Real-World Large-Scale Multi-Database Text-to-SQL](250324_LinkAlign_Scalable_Schema_Linking_Real_World_Large_Scale_Multi_Database.md) · 250324
- **next** [Text-to-SPARQL Generation with Reinforcement Learning: A GRPO-based Approach on DBLP](260520_Paper_Text_To_SPARQL_Generation_With_Reinforcement_Learning_GRPO_DBLP.md) · 260520
- **peer** [What Predicts Correctness in Text-to-SQL? A Selective-Prediction Study](260707_Paper_What_Predicts_Correctness_In_Text_To_SQL_Selective_Prediction_Study.md) · 260707

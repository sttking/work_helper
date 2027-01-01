# SQL-Zero: Self-Evolving Text-to-SQL

**Source** arXiv preprint · 2026-09-04 · [original](https://arxiv.org/abs/2609.04697) · Daniel Machado Pedrozo, Julia Soares Dollis, Bryan Lincoln Marques de Oliveira, Vinicius Alboneti Aguiar, Sávio Salvarino Teles de Oliveira, Telma Woerle de Lima Soares
**Difficulty** L3 · **Verdict** CORE

## Abstract

Competitive text-to-SQL training normally depends on human-annotated question/SQL pairs, which are expensive, domain-bound and the bottleneck for reaching new databases. **SQL-Zero** shows a competitive solver can be trained with **zero annotated pairs**. It is a proposer-solver self-play: a *challenger* and a *solver* start from the same base LLM, and the only ground truth is execution against the database. The challenger generates SQL pairs calibrated to the solver's current level, targeting "hard but solvable", and both roles are updated with GRPO in alternating turns, with a template-level repetition penalty on the challenger to prevent diversity collapse. Training on BIRD databases with no labels lifts the zero-shot base on BIRD dev by **6.6 points at 3B and 7.3 points at 7B**. It also scores above a matched control trained under the same recipe on human BIRD gold over the same databases, though the authors note an exact paired test does not resolve that margin. Transfer is scale-dependent: at 3B every iteration beats the base on unseen Spider databases and under lexical perturbation (Spider-Syn), degrading less than the gold-trained control, whereas **at 7B only the first self-play iteration preserves transfer**.

## Progression
- **prev** [OmniSQL: Synthesizing High-quality Text-to-SQL Data at Scale](../nl2sql/250304_OmniSQL_Synthesizing_Text_to_SQL_Data_At_Scale.md) · 250304 — synthetic text-to-SQL data at scale; SQL-Zero replaces the fixed generator with a GRPO-trained challenger co-evolving with the solver
- **prev** [SemanticAgent: A Semantics-Aware Framework for Text-to-SQL Data Synthesis](../nl2sql/260423_SemanticAgent_Semantics_Aware_Text_to_SQL_Data_Synthesis.md) · 260423 — semantics-aware synthesis; SQL-Zero drops annotated seeds entirely, execution is the only oracle
- **prev** [Reinforcement Learning without Ground-Truth Solutions can Improve LLMs](260625_Paper_Reinforcement_Learning_Without_Ground_Truth_Solutions_Can_Improve_LLMs_RiVER.md) · 260625 — label-free RL; SQL-Zero applies it to text-to-SQL with self-play and matches a gold-trained control on BIRD
- **prev** [Arctic-Text2SQL-R1: Simple Rewards, Strong Reasoning in Text-to-SQL](../nl2sql/250522_Arctic_Text2SQL_R1_Simple_Rewards_Strong_Reasoning.md) · 250522 — GRPO with execution reward on gold pairs; SQL-Zero removes the gold pairs

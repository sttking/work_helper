# Single-Database Rewards Are Hackable: Counterfactual Execution for Trustworthy Text-to-SQL RL

**Source** arXiv preprint · 2026-11-25 · [original](https://arxiv.org/abs/2611.34363) · Shreshth Rai, Rishii Kumar Singh, Aksh Aggarwal (Delhi Technological University)
**Difficulty** L3 · **Verdict** CORE

## Abstract

Text-to-SQL RL pays a query when its result matches the reference on one database, so a wrong query can match by luck when the data lack the rows that expose its bug — e.g. counting distinct orders instead of distinct customers passes when every buyer placed one order. The counterfactual-database (CF) reward also runs the agent's final query on two (rarely three) hidden, code-generated copies of the database, each applying one rule edit to the slice the question reads: answer-changing edits defeat literal smuggling and hard-coded IDs, answer-preserving edits add rows that expose one bug family (duplicates, join fan-out, missing filters, superseded records). The strict form pays only if every database matches; the mean form pays by the share matched. On 1,302 synthetic retail audit questions with blind copies, the strict form cuts buggy queries paid in full from 29.5% to 16.8% and reward hacks from 54.1% to 1.9%, rejecting 0 of 2,847 correct queries; copies from a family-blind generator do about as well, and a single larger database catches accidents but not exploits. The authors also report an exploit in AgentTune's SQL reward (fixed upstream). The training result is a null: in a three-seed GRPO comparison on a 3.35B model, the CF reward verified 8.4% of in-domain test samples vs 11.7% for the single-DB reward, because the two rewards disagreed on only 5–7% of rollouts; on Spider it gained 1.6 test-suite points, within seed noise, and one seed reverses both signs. One synthetic schema, one small model, 60 GRPO steps.

## Progression
- **prev** [Semantic Evaluation for Text-to-SQL with Distilled Test Suites](201006_Test_Suite_Semantic_Evaluation_Text_to_SQL.md) · 201006 — multi-database denotation oracle moved from evaluation (distilled test suites) into the RL reward (counterfactual copies)
- **prev** [Arctic-Text2SQL-R1: Simple Rewards, Strong Reasoning in Text-to-SQL](250522_Arctic_Text2SQL_R1_Simple_Rewards_Strong_Reasoning.md) · 250522 — the single-database execution-only reward whose hackability this paper measures and hardens
- **empirical_backup** [SpotIt+: Verification-based Text-to-SQL Evaluation with Database Constraints](260304_SpotIt_Plus_Verification_Based_Text_to_SQL_Evaluation.md) · 260304

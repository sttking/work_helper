# LuthorSQL: A One-Pass Text-to-SQL Model as System 1 for a Slower LLM Agent

**Source** arXiv · 2026-11-13 · [original](https://arxiv.org/abs/2611.17780) · Ibrahim Memon, Armin Karamzade, M. Hanif Jhaveri, Roy Fox (UC Irvine)
**Difficulty** L2 · **Verdict** KEEP
**Source access** Abstract and introduction read from the PDF; the remaining sections were not read, so figures beyond the abstract are unverified.

## Abstract

Frontier LLM agents that query databases with tools are among the most accurate text-to-SQL systems, but per-query calls to a hosted model are slow, costly and expose sensitive organizational queries to external APIs (the paper puts a Claude Opus 5.5 agent at 10,000 queries a day at over $70,000 a year at list price). LuthorSQL is a non-autoregressive 7B text-to-SQL model (a LoRA adapter on OmniSQL-7B) that makes a single forward pass to predict slot scores over a bounded plan grammar, compiles and runs up to 32 candidate plans, and picks an answer with a trained validator. Alone it reaches 68.03% execution accuracy on BIRD's hidden test set at 0.84 s per question on one GPU, keeps that accuracy in 9 GB with 8-bit weights, and transfers zero-shot to Snowflake, BigQuery, MySQL, PostgreSQL and DuckDB within 3.1 points of its native SQLite accuracy. Used as a System 1 gate in a pre-registered confidence cascade in front of Claude Opus 5.5 over 227 questions on databases published after Opus's training cutoff, it answers nearly half of the questions locally and cuts API cost by 33.3% at the same accuracy. Contamination probing shows Opus reproduces 48–92% of public-benchmark gold queries verbatim without seeing the schema, yet its tool-assisted accuracy holds on renamed schemas and reaches 95.6–97.4% on post-cutoff databases.

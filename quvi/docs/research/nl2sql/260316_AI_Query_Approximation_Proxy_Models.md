# 100x Cost & Latency Reduction: Performance Analysis of AI Query Approximation using Lightweight Proxy Models

**Source** arXiv preprint · 2026-03-16 · [original](https://arxiv.org/abs/2603.15970) · Yeounoh Chung, Rushabh Desai, Jian He, Yu Xiao, Thibaud Hottelier, Yves-Laurent Kom Samo, Pushkar Khadilkar, Xianshun Chen, Sam Idicula, Fatma Özcan, Alon Halevy, Yannis Papakonstantinou (Google) — v1 2026-03-16, **last revised v6 2026-04-14** (verified against v6; v1↔v6 differ only in an author-name typo, a stray `[cite:]` artifact, and a corrected MRL citation — **no figures changed**)
**Difficulty** L2 · **Verdict** CORE
> **Baseline and hardware, both previously unstated**: the LLM baseline is **Gemini 2.5-Flash**, described as "the most accurate and also the most expensive baseline"; the approach is claimed **LLM-agnostic**. All proxy training and inference ran on **standard vCPUs (8 vCPU / 16 GB), no GPUs** — a deliberate design choice, since "the proxy models are sufficiently lightweight to deliver high performance on commodity hardware."

## Abstract

Major data warehouse/database vendors are introducing AI Queries as SQL extensions — the concept of embedding LLM-evaluated functions and conditions within SQL to query structured + unstructured data in a unified way. However, running an LLM function over thousands to millions of rows causes cost and latency to explode. This paper evaluates a method that trains a lightweight proxy model (logistic regression) on top of embedding vectors to **reduce the cost and latency of the semantic filter (AI.IF) operator by 100x or more** while maintaining accuracy. It is validated on 12 diverse datasets, including a 10M-row Amazon reviews benchmark, and is implemented on Google BigQuery (OLAP, online proxy) and AlloyDB (HTAP, offline pre-trained proxy), demonstrating practicality for both ad hoc queries and latency-critical applications.

## Progression
- **prev** [Beyond Static Pipelines: Learning Dynamic Workflows for Text-to-SQL (SquRL)](260217_Beyond_Static_Pipelines_SquRL.md) · 260217

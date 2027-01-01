# AutoSaddler: Automatic Harness Optimization with Durable Updates from Agent Execution Traces

**Source** arXiv preprint · 2026-08-24 · [original](https://arxiv.org/abs/2608.23041) · Sungho Park, Wonjoong Kim, Rongyuan Tan, Jue Zhang, Wook-Shin Han, Pengfei Gao, Chanyoung Park, Yongqiang Yao, Rao Fu, Elsie Nallipogu, Qingwei Lin, Saravan Rajmohan, Dongmei Zhang (affiliations not listed on the arXiv abstract page; the project is hosted on a Microsoft domain)
**Difficulty** L3 · **Verdict** CORE
- **Source access**: arXiv abstract page only (no PDF read). The abstract carries the formulation, the three components, the three benchmark deltas and the three ablation findings. The patch language, the mini-batch size, the validation split and the 15 figures are not visible. Project site and code: https://aka.ms/AutoSaddler-website

## Abstract

LLM agents remain unreliable on long-horizon tasks, where small local failures compound into overall task failure. External harnesses substantially improve robustness, but harness design is **manual and expensive**, requiring a search over a large space of prompts, tool configurations and control logic. **AutoSaddler** formulates harness improvement as an **offline learning problem** and iteratively updates the harness using **failure signals from mini-batches**. It combines **failure-trace diagnosis**, **structured patch generation that treats the harness as code**, and **validation-based update selection**. On GAIA2, SWE-Bench Pro and Terminal-Bench 2.0 it improves over the corresponding base harnesses by **9.0, 9.6 and 10.0 percentage points**. Ablations identify three ingredients: **deep debugging rather than shallow reflection**, **targeted modifications rather than unconstrained editing**, and **generalization-aware selection rather than trajectory-specific repair**.

## Progression
- **prev** [Better Harness: A Recipe for Harness Hill-Climbing with Evals](260408_blog_better_harness_hill_climbing_evals.md) · 260408 — human hill-climbing of the scaffold; AutoSaddler automates diagnosis, patch and accept

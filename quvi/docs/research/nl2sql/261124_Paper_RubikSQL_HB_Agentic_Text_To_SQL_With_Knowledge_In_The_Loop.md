# RubikSQL-HB: Agentic Text-to-SQL with Knowledge in the Loop

**Source** arXiv preprint · 2026-11-24 · [original](https://arxiv.org/abs/2611.32772) · Haorui Jia, Zihan Qu, Yundi Dong, Ziyang Mei, Chi Zhang, Zezhi Zheng, Dousheng Zhao, Jiahao Zhang, Zui Chen, Han Li
**Difficulty** L2 · **Verdict** CORE
**Source access** Only the arXiv abstract page was read; claims below are the abstract's and the full paper is unverified.

## Abstract

RubikSQL-HB argues that a database agent needs more than schema structure: business meanings, stored values and reference queries each become relevant at different points in its reasoning. It exposes them as queryable, database-specific knowledge workspaces on the HeavenBase platform, and the interface stays available while the agent builds and investigates an answer instead of being front-loaded into the prompt. Candidate agents interleave knowledge access with SQL construction and execution, and a downstream Judge reuses the same interfaces to investigate disagreements between candidates. A two-stage example interface separates discovering a reference question from expanding its SQL. On a 500-question BIRD Mini-Dev evaluation the full pipeline reaches 75.2% execution accuracy, against 71.2% for first-candidate selection and 70.4% for execution-majority voting, with a correct candidate present for 79.0% of questions. The raw-knowledge condition, which also regenerates candidates without the built workspace, is 3.0 points lower, and adjudication with tools and revision accounts for most of the gain over the selection baselines. Further archived runs and a versioned development study illustrate semantic revision recovering answers absent from the original candidate pools and recurring corrections turning into reusable execution checks.

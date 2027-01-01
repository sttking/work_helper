# Git4Data: Database-Native Version Control for AI Agents

**Source** arXiv preprint · 2026-09-02 · [original](https://arxiv.org/abs/2609.02106) · Hongshen Gou, Zuyu Zhang, Yuze Sun, Peng Xu, Feng Tian, Long Wang, Jianguo Wang
**Difficulty** L2 · **Verdict** CORE

## Abstract

LLM agents increasingly explore many candidate states of relational data in parallel, and each such state should stay isolated, reproducible, and auditable — preferably through the same SQL interface used for ordinary data work. Existing tools cover this only partially: source-code version control does not scale to large datasets, while relational databases manage large data efficiently but rarely expose native branching, comparison, and merging. Git4Data is a database-native version-control layer for agentic workflows that treats a database as a repository and a table as a versioned object, exposing Git-style operations — snapshot/tag, branch, diff, and merge with explicit conflict-resolution policies — through SQL extensions. It is implemented in MatrixOne, a cloud-native relational database, and leverages immutable object storage and MVCC so that the cost of these operations is proportional to the size of the change rather than the size of the data. On the BranchBench agentic branching workloads it outperforms DoltDB by up to an order of magnitude.

## Progression

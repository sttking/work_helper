# Surprising Effectiveness of Self-Demonstrations in Enhancing Schema-Ontology Mapping with LLMs

**Source** arXiv preprint · 2026-09-12 · [original](https://arxiv.org/abs/2609.13776) · Siddhesh Thombre, Manasi Patwardhan, Sunita Sarawagi
**Difficulty** L2 · **Verdict** CORE

## Abstract

Integrating heterogeneous relational databases into a centralized ontology stays hard because of semantic heterogeneity, cryptic schema naming, missing metadata, and the abstraction gap between relational schemas and ontological models. The authors first show that applying LLMs directly — one-shot prompting, or naive multi-stage pipelines — performs poorly on schema-ontology mapping, then propose a self-demonstration-driven approach built on two strategies: a neuro-symbolic decomposition of the task into cascaded sub-tasks, where symbolic constraints structure the search space and the LLM performs semantic reasoning inside each focused sub-task, and automatically generated pattern-guided, dependency-aware demonstrations that supervise each sub-task. On the three most challenging scenarios of the RODI benchmark the approach reports state-of-the-art performance, ahead of both traditional schema-to-ontology mapping techniques and recent LLM-based schema-to-ontology and schema-matching approaches by 25 F1 percentage points. Ablations attribute the gains to the pattern-guided self-demonstrations and report the neuro-symbolic decomposition as complementary to them.

# Output Format x Model Identity: Interaction Effects in Single-Round Coding Agent Performance

**Source** arXiv preprint · 2026-07-23 · [original](https://arxiv.org/abs/2607.21674) · Yang Yang (affiliation not listed on the arXiv abstract page)
**Difficulty** L3 · **Verdict** CORE

## Abstract

The paper runs a **format × model factorial** on single-round coding agents and reports that "output format is not a neutral implementation detail — it can reorder model" rankings and decide whether an agent succeeds at all. Three models (DeepSeek V4, Doubao 2.0 Pro, Qwen 3.7 Max) are crossed with three patch formats (full file, JSON Patch, unified diff) over **6 tasks across 4 open-source projects, 20 repetitions each — 4,013 runs total**. The interaction is strong and non-transitive: **Doubao reaches 94% success with JSON Patch**, **DeepSeek 66% with unified diff**, **Qwen 50% with full-file** — no format is universally optimal, and each model's best format is a different one. A **"format misuse"** failure mechanism is identified, in which agents apply fixes with excessive scope under a format that permits it. Reproducible experimental data is released on Zenodo (10.5281/zenodo.21505157).

## Progression
- **next** [The Devil Is in the Interface: Evaluating How Tool Architecture Shapes Coding Agent Behavior](../agent_engineering/260811_Paper_The_Devil_Is_In_The_Interface_Evaluating_How_Tool_Architecture_Shapes_Coding_Agent_Behavior.md) · 260811

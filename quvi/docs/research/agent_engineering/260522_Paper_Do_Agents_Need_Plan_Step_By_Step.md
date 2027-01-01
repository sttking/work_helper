# Do Agents Need to Plan Step-by-Step? Rethinking Planning Horizon in Data-Centric Tool Calling

**Source** CAIS 2026 · 2026-05-22 · [original](https://arxiv.org/abs/2605.08477) · Naoki Otani, Nikita Bhutani, Hannah Kim, Dan Zhang, Estevam Hruschka — all **Megagon Labs**, Mountain View, California
**Difficulty** L2 · **Verdict** CORE

## Abstract
Systematically compares the two paradigms of explicit planning in data-centric tool calling — full-horizon (FH, generating the entire plan before execution) and single-step horizon (SH, interleaving incremental reasoning + observation at every action). It re-examines, on well-defined data-centric tasks, the assumption that SH is essential for eager execution monitoring. In experiments controlling for topological complexity (depth, breadth) and tool robustness, it shows that FH planning + lazy replanning achieves accuracy on par with SH while using 2-3x fewer tokens. Across Knowledge Base QA and Multi-hop QA benchmarks, SH offered no meaningful advantage in handling deep or wide execution graphs, and was in fact more prone than FH to falling into repetitive loops upon tool failure.

## Progression
- **prev** [ReAct: Synergizing Reasoning and Acting in Language Models](221006_ReAct_Reasoning_And_Acting.md) · 221006
- **next** [Prefix Executability: Evaluating Tool-Using Agents Beyond Final Success](../agent_evaluation/261029_Paper_Prefix_Executability_Evaluating_Tool_Using_Agents_Beyond_Final_Success.md) · 261029 — that study found full-horizon planning matches step-by-step on accuracy; scored by prefix, plan-conditioned execution raises final success while lowering TER unless the plan is verified first

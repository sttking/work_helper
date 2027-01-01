# Agent Memory: Characterization and System Implications of Stateful Long-Horizon Workloads

**Source** arXiv preprint · 2026-06-05 · [original](https://arxiv.org/abs/2606.06448) · Yasmine Omri, Ziyu Gan, Zachary Broveak, Robin Geens, Zexue He, Alex Pentland, Marian Verhelst, Tsachy Weissman, Thierry Tambe
**Difficulty** L3 · **Verdict** CORE
---

## Abstract

As LLM agents are increasingly deployed on long-horizon tasks requiring continuous reasoning over extended interaction history, agent memory is no longer an algorithmic problem but a **systems problem**. This paper presents the **first systems characterization of agent memory**. It classifies memory design into a four-axis taxonomy and, with a **phase-aware profiling harness**, attributes cost to three phases: construction / retrieval / generation. It comparatively analyzes 10 representative memory systems spanning flat retrieval, LLM-mediated extraction, fact consolidation, and agentic control flow across 2 benchmark suites, and from this derives **10 system recommendations** covering construction scheduling · capability floor · amortization · freshness-latency tradeoff · fleet-scale operation. Core message: memory quality is not determined by algorithms alone; the serving decisions of *when and how memory is written and read* dominate cost and latency. The three headline findings the authors state are that **construction dominates lifecycle cost**, that **systems differ by orders of magnitude in efficiency** (26.7× total energy, 47× energy-per-correct-answer, ~200× query latency), and that design choices impose **fundamental tradeoffs between construction time, query latency, and accuracy**.

---

## Progression
- **peer** [EMBER: Efficient Memory via Budgeted Evidence Retention for Long-Horizon Agents](260604_Paper_EMBER_Efficient_Memory_Budgeted_Evidence_Retention_Long_Horizon_Agents.md) · 260604 · [Control-Plane Placement Shapes Forgetting: An Architectural Study of Agent Memory Across Thirteen System Configurations](260614_Paper_Control_Plane_Placement_Shapes_Forgetting_Architectural_Study_Agent_Memory.md) · 260614
- **see also** [The Memory Problem: Baseten's Research Team on Amortized KV-Cache Compression](260629_Blog_The_Memory_Problem_Baseten_Compile_26.md) · 260629

# Less Context, Better Agents: Efficient Context Engineering for Long-Horizon Tool-Using LLM Agents

**Source** arXiv preprint · 2026-06-08 · [original](https://arxiv.org/abs/2606.10209) · Abhilasha Lodha, Mahsa Pahlavikhah Varnosfaderani, Abir Chakraborty, Abhinav Mithal (**Microsoft**)
**Difficulty** L2 · **Verdict** KEEP
---

## Abstract

LLMs deployed as autonomous agents in enterprise workflows run into the problem that the **verbose tool responses** returned by enterprise systems induce context overflow·stale-state errors·high inference cost. This paper addresses the problem on a real task — automating expense itemization using Model Context Protocol (MCP) tools in Microsoft Dynamics 365 Finance and Operations. On a 50-task hotel expense benchmark, it evaluates four GPT-5-based context configurations — (1) no user model, (2) keep full conversation history, (3) prune to the most recent 5 tool call/response pairs, (4) prune + automatic summarization — averaged over 5 independent runs. The baseline (no user model) reaches only 8.0% complete itemization, full-context lifts it to 71.0% but consumes 1,480,996 tokens·14.56 hours per task. Pruning to the most recent 5 rises to 79.0% while dropping to 535,274 tokens·5.39 hours, and adding summarization on top achieves **91.6% complete itemization·99.64% average amount itemized** at 553,374 tokens·5.79 hours — that is, recency-based selective retention + compressive summarization improves reliability and efficiency *simultaneously* over keeping full history. The paper also reports confidence intervals, effect sizes, pruning/summary window sensitivity, failure analysis, and Claude Sonnet 4.5 cross-model evidence.

---

## Progression
- **rival** [Squeez: Task-Conditioned Tool-Output Pruning for Coding Agents](260404_Squeez_Task_Conditioned_Tool_Output_Pruning.md) · 260404 — learned per-output pruning vs recency-window history pruning
- **peer** [Developing Adaptive Context Compression Techniques for Large Language Models in Long-Running Interactions](260331_Developing_Adaptive_Context_Compression_LLMs_Long_Running_Interactions.md) · 260331 · [Density-aware Soft Context Compression with Semi-Dynamic Compression Ratio](260326_Density_Aware_Soft_Context_Compression_Semi_Dynamic_Ratio.md) · 260326 · [Decision-Aware Memory Cards: Counterfactual-Inspired Context Selection and Compression for Tool-Using LLM Agents](260606_Paper_Decision_Aware_Memory_Cards_Counterfactual_Inspired_Context_Selection_Compression.md) · 260606 · [EMBER: Efficient Memory via Budgeted Evidence Retention for Long-Horizon Agents](260604_Paper_EMBER_Efficient_Memory_Budgeted_Evidence_Retention_Long_Horizon_Agents.md) · 260604
- **theoretical_motivation** [Better tools made Copilot code review worse. Here's how we actually improved it.](../agent_engineering/260710_Blog_Better_Tools_Made_Copilot_Code_Review_Worse.md) · 260710

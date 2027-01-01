# Squeez: Task-Conditioned Tool-Output Pruning for Coding Agents

**Source** arXiv preprint · 2026-04-04 · [original](https://arxiv.org/abs/2604.04979) · Ádám Kovács (KR Labs — kovacs@krlabs.eu)
**Difficulty** L2 · **Verdict** CORE

## Abstract
Coding agents repeatedly consume tool observations, but the information actually needed for the next step is only a tiny fraction of each observation. This paper defines the task-conditioned tool-output pruning problem: given a focused query and a single tool output, return the smallest verbatim evidence block the agent should examine next. The authors present a benchmark of 11,477 examples — built from SWE-bench repository interactions and synthetic multi-ecosystem tool outputs — together with a manually curated test set of 618 examples. A Qwen 3.5 2B model fine-tuned with LoRA achieves recall 0.86 and F1 0.80 while removing 92% of the input tokens, beating zero-shot Qwen 3.5 35B A3B by 11 recall points and outperforming every heuristic baseline by a large margin.

## Progression
- **rival** [Less Context, Better Agents: Efficient Context Engineering for Long-Horizon Tool-Using LLM Agents](260608_Paper_Less_Context_Better_Agents_Efficient_Context_Engineering_Long_Horizon_Tool_Using_LLM_Agents.md) · 260608 — learned per-output pruning vs recency-window history pruning
- **rival** [Cache-Aware Prompt Compression: A Two-Tier Cost Model for LLM API Caching](260717_Paper_Cache_Aware_Prompt_Compression_Two_Tier_Cost_Model_For_LLM_API_Caching.md) · 260717 — query-aware compression measured as the most expensive strategy at ordinary ratios
- **peer** [TextReg: Mitigating Prompt Distributional Overfitting via Regularized Text-Space Optimization](260520_Paper_TextReg_Mitigating_Prompt_Distributional_Overfitting_Regularized_Text_Space.md) · 260520 · [ToolChoiceConfusion: Causal Minimal Tool Filtering for Reliable LLM Agents](../agent_engineering/260605_Paper_ToolChoiceConfusion_Causal_Minimal_Tool_Filtering_Reliable_LLM_Agents.md) · 260605 · [The expanding toolkit](../agent_engineering/260508_Blog_The_Expanding_Toolkit.md) · 260508

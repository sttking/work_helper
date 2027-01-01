# A Self-Evolving Framework for Efficient Terminal Agents via Observational Context Compression (TACO)

**Source** arXiv 2604.19572 · 2026-04-21 · [original](https://arxiv.org/abs/2604.19572) · Jincheng Ren, Siwei Wu, Yizhi Li, Kang Zhu, Shu Xu, Boyu Feng, Ruibin Yuan, Wei Zhang, Riza Batista-Navarro, Jian Yang, Chenghua Lin
**Difficulty** L2 · **Verdict** CORE

## Abstract

As model capability improves, research is shifting toward long-horizon, multi-turn, terminal-centric agentic tasks, where raw environment feedback is preserved in the interaction history to support future decisions. However, repeatedly preserving this feedback accumulates redundancy, causing token cost to grow quadratically with the number of steps. Observation compression can mitigate this, but the heterogeneity of terminal environments makes heuristic / fixed-prompt methods hard to generalize. **TACO** is a plug-and-play, self-evolving Terminal Agent Compression framework for existing terminal agents that automatically discovers and refines compression rules from interaction trajectories. On TerminalBench (TB 1.0/2.0) and four additional benchmarks (SWE-Bench Lite, CompileBench, DevEval, CRUST-Bench), it delivers consistent performance gains across major agent frameworks and strong backbone models. On MiniMax-2.5 it improves benchmark performance while **reducing token overhead by about 10%**, achieves a **consistent 1-4% gain** on TerminalBench, and yields a **2-3% accuracy improvement** under the same token budget.

## Progression
- **peer** [AGORA: Adapter-Grounded Observation-Action Retention for Inference-Free Prompt Compression in LLM Agents](260526_AGORA_Adapter_Grounded_Observation_Action_Retention_Inference_Free_Prompt_Compression.md) · 260526

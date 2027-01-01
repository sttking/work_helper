# Meet KARL: A Faster Agent for Enterprise Knowledge, powered by custom RL

**Source** Databricks · 2026-03-05 · [original](https://www.databricks.com/blog/meet-karl-faster-agent-enterprise-knowledge-powered-custom-rl) · Databricks AI Research
**Difficulty** L3 · **Verdict** CORE
- **Note on sourcing**: the blog itself is short — three sections, no numbers beyond "a few thousand GPU hours", and it never mentions OAPL, KARLBench, or any model comparison. Everything technical below comes from the linked tech report ([databricks.com/karl.pdf](https://www.databricks.com/karl.pdf) = [arXiv:2603.05218](https://arxiv.org/abs/2603.05218), 5 Mar 2026, 77 pages), which is where the claims should be attributed.

## Summary
- Databricks post-trained an open MoE (GLM 4.5 Air) into KARL, an enterprise-search agent, using off-policy RL and entirely synthetic data on a few thousand GPU hours.
- The claim is Pareto, not parity: a single call lands mid-table on quality and top of the table on cost and latency, and frontier-matching arrives only with parallel rollouts.
- RL rather than distillation is the load-bearing choice — SFT-distilled experts scale in-distribution but flatline outside it, while RL gains in both.

## Progression
This post's foundational paper, [KARL: Knowledge Agents via Reinforcement Learning](260305_KARL_Knowledge_Agents_Via_Reinforcement_Learning.md), is registered in the ontology category. From a model_training perspective: where 「ToolRL: Reward is All Tool Learning Needs」 demonstrated the general-purpose effectiveness of GRPO-based tool-use RL, this post presents a real-world case of achieving a cost-performance Pareto optimum versus frontier models — in the specific domain of enterprise search — by combining off-policy RL (OAPL) with synthetic data. Where 「SWE-grep: RL for Multi-Turn, Fast Context Retrieval」 applied multi-turn RL to a code-search agent, KARL applies large-scale off-policy RL to an enterprise document-search agent and demonstrates scalability.

- **next** [EpisTwin: KG-Grounded Neuro-Symbolic Personal AI](../ontology/260306_EpisTwin_KG_Grounded_Neuro_Symbolic_Personal_AI.md) · 260306
- **peer** [KARL: Knowledge Agents via Reinforcement Learning](260305_KARL_Knowledge_Agents_Via_Reinforcement_Learning.md) · 260305

# Beyond Reward Engineering: A Data Recipe for Long-Context Reinforcement Learning

**Source** arXiv preprint · 2026-06-17 · [original](https://arxiv.org/abs/2606.18831) · Xiaoyue Xu, Sikui Zhang, Xiaorong Wang (OpenBMB), Xu Han, Chaojun Xiao (Tsinghua University, corresponding)
**Difficulty** L3 · **Verdict** CORE

## Abstract
Long-context reasoning is an essential capability when an LLM reasons over long trajectories as an autonomous agent, and RL has emerged as the dominant paradigm for boosting this capability. Yet most prior work **focuses on reward engineering and leaves training-data diversity impoverished**. This paper revisits the problem from a **data-centric perspective** and shows that, without sophisticated reward design, **a simple data recipe alone** — paired with a minimal outcome-based GRPO configuration — substantially improves long-context reasoning. The recipe constructs and curates 8 datasets (~14K examples) targeting three complementary task families — retrieval, multi-evidence synthesis, reasoning. On three models Qwen3-4B/8B/30B-A3B, it surpassed existing RL training sets with an average +7.2/+3.2/+6.4 points across 7 long-context benchmarks, and this gain transfers to agentic tasks: continuing RL on an agent-tuned model with the same recipe yielded GAIA +4.8 and BrowseComp +7.0 points.

## Progression
- **prev** [Demystifying Reinforcement Learning for Long-Horizon Tool-Using Agents: A Comprehensive Recipe](260323_Demystifying_RL_Long_Horizon_Tool_Using_Agents.md) · 260323 — The immediate predecessor in the progression
- **peer** [AGRO-SQL: Agentic GRPO with High-Fidelity Data Synthesis](../nl2sql/251229_AGRO_SQL_Agentic_GRPO_With_Data_Synthesis.md) · 251229

# InfoMem: Training Long-Context Memory Agents with Answer-Conditioned Information Gain

**Source** arXiv preprint · 2026-06-02 · [original](https://arxiv.org/abs/2606.03329) · Tiancheng Han, Yong Li, Wuzhou Yu, Qiaosheng Zhang, Wenqi Shao — **Tongji University**, **Shanghai Innovation Institute**, **Shanghai AI Laboratory**
**Difficulty** L3 · **Verdict** CORE
---

## Abstract

On long-context tasks, an LLM must identify and preserve relevant information. This paper addresses the **chunk-wise memory agent** paradigm: read a document sequentially, update memory compactly, and generate the answer from the accumulated memory alone. Existing RL-based chunk-wise agents rely on (1) a sparse final-answer reward, or (2) a lexical (token-overlap) intermediate reward on memory/retrieval actions. This paper proposes **InfoMem** — a reward mechanism that evaluates the usefulness of the final memory as **answer-conditioned information**. That is, it directly measures how well the final memory supports the ground-truth answer.

---

## Progression
- **next** [Learning What to Remember: A Cognitively Grounded Multi-Factor Value Model for Agentic Memory](260611_Learning_What_To_Remember_Cognitively_Grounded_Multi_Factor_Value_Model_For_Agentic_Memory.md) · 260611 — A single info-gain axis vs 7 cognitive factors across multiple axes
- **rival** [Multi-Head Recurrent Memory Agents](260701_Paper_Multi_Head_Recurrent_Memory_Agents.md) · 260701 — trained long-context memory agent (answer-conditioned info gain) vs training-free
- **peer** [Memex(RL): Scaling Long-Horizon LLM Agents via Indexed Experience Memory](260304_Memex_RL_Scaling_Long_Horizon_LLM_Agents_Indexed_Experience_Memory.md) · 260304 · [EMBER: Efficient Memory via Budgeted Evidence Retention for Long-Horizon Agents](260604_Paper_EMBER_Efficient_Memory_Budgeted_Evidence_Retention_Long_Horizon_Agents.md) · 260604
- **see also** [User Preference Modeling for Conversational LLM Agents: Weak Rewards from Retrieval-Augmented Interaction](260321_User_Preference_Modeling_Conversational_LLM_Agents_Weak_Rewards_Retrieval_Augmented_Interaction.md) · 260321

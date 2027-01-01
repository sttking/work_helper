# Cognitive Architectures for Language Agents (CoALA)

**Source** arXiv · 2023-09-05 · [original](https://arxiv.org/abs/2309.02427) · Theodore R. Sumers, Shunyu Yao, Karthik Narasimhan, Thomas L. Griffiths (Princeton University)
**Difficulty** L2 · **Verdict** CORE

## Abstract

This paper proposes **CoALA (Cognitive Architectures for Language Agents)**, a unified framework for systematically designing and analyzing language agents. It starts from the insight that although LLM-based agents (ReAct, Reflexion, Voyager, Generative Agents, etc.) use different memory, action, and decision-making structures, a common structure runs through all of them. CoALA decomposes an agent along three axes: (1) **modular memory** — working, episodic, semantic, procedural; (2) a **structured action space** of **four categories** — `grounding` (the only external one) plus `retrieval`, `reasoning`, `learning`; and (3) **generalized decision-making**, structured as **two stages per cycle** — a *planning stage* in which reasoning and retrieval actions propose / evaluate / select alternatives (sub-stages that "could interleave or iterate to build up multi-step simulations") and an *execution stage*, with each cycle yielding **either an external grounding action or an internal learning action**. The framework grafts the traditions of **production systems** and **cognitive architectures (Soar, ACT-R)** onto LLM agents; the opening arc is "from strings to symbolic AGI", reading an LLM as a *probabilistic production system* and prompt engineering as *control flow*.

⚠️ Two attributions previously recorded here are not in the paper. **Tulving is never cited** (zero occurrences) — CoALA's stated lineage is production systems and Soar/ACT-R, not Tulving's episodic/semantic distinction. And **MemGPT is never mentioned** (zero occurrences; it postdates CoALA v1 and is still absent from v3, Mar 2024) — the OS-virtual-memory contrast is *our* editorial framing, not the paper's differentiation.

## Progression
- **next** [MemGPT: Towards LLMs as Operating Systems](231012_MemGPT_Towards_LLMs_As_Operating_Systems.md) · 231012
- **see also** [Is Agent Memory a Database? Rethinking Data Foundations for Long-Term AI Agent Memory](260525_Is_Agent_Memory_A_Database_Rethinking_Data_Foundations_Long_Term_AI_Agent_Memory.md) · 260525 · [Compressive Transformers for Long-Range Sequence Modelling](191113_Compressive_Transformers_Long_Range_Sequence_Modelling.md) · 191113

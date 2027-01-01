# LongAgent: Scaling Language Models to 128k Context through Multi-Agent Collaboration

**Source** arXiv preprint · 2024-02-18 · [original](https://arxiv.org/abs/2402.11550) · Jun Zhao, Can Zu, Hao Xu, Yi Lu, Wei He, Yiwen Ding, Tao Gui, Qi Zhang, Xuanjing Huang (Fudan University)
**Difficulty** L2 · **Verdict** CORE

## Abstract
LongAgent scales a short-context model (LLaMA-7B, 4k window) to an effective 128k context through multi-agent collaboration rather than through architectural context extension. **It takes as its explicit starting point the degradation documented in [Lost in the Middle (230706)](230706_lost_in_the_middle.md) — that even GPT-4 and Claude 2 mis-handle inputs beyond 100k tokens because attention fails to focus on mid-context evidence — and argues that the remedy is decomposition across agents rather than a longer window.** A leader agent interprets user intent and directs a team of member agents, each holding one document chunk in its short window, to retrieve the information the query needs. The central difficulty is that with dozens to hundreds of members, member hallucinations make the leader's aggregation unreliable; LongAgent therefore introduces an inter-member communication mechanism that surfaces and resolves response conflicts through information sharing before the leader commits. The resulting team beats GPT-4 on 128k-length retrieval and multi-hop question answering.

## Progression
- **prev** [Lost in the Middle: How Language Models Use Long Contexts](230706_lost_in_the_middle.md) · 230706 — LongAgent turns the lost-in-the-middle diagnosis into a design rule: no instance holds a long context
- **prev** [Extending Context Window via Positional Interpolation](230627_position_interpolation.md) · 230627 — LongAgent scales effective context by replicating short-context agents instead of extending the window
- **next** [Chain of Agents: Large Language Models Collaborating on Long-Context Tasks](240604_Chain_Of_Agents_LLMs_Collaborating_On_Long_Context_Tasks.md) · 240604 — CoA replaces LongAgent parallel leader/member fan-out with a sequential worker chain + manager
- **next** [LSTM-MAS: A Long Short-Term Memory Inspired Multi-Agent System for Long-Context Understanding](260117_LSTM_MAS_Multi_Agent_Long_Context.md) · 260117 — LSTM-MAS differentiates from LONGAGENT parallel aggregation with a gated sequential chain

# Chain of Agents: Large Language Models Collaborating on Long-Context Tasks

**Source** NeurIPS 2024 · 2024-06-04 · [original](https://arxiv.org/abs/2406.02818) · Yusen Zhang, Ruoxi Sun, Yanfei Chen, Tomas Pfister, Rui Zhang, Sercan Ö. Arik (Penn State University; Google Cloud AI Research)
**Difficulty** L2 · **Verdict** CORE

## Abstract
Chain-of-Agents (CoA) frames long-context processing as a multi-agent aggregation problem, positioned explicitly against the two prevailing strategies: input reduction via RAG, which cannot guarantee that the retrieved chunks cover the needed evidence, and context-window extension, which struggles to focus on pertinent information once the window is large. **It follows [LongAgent (240218)](240218_LongAgent_Scaling_Language_Models_128k_Context_Multi_Agent_Collaboration.md), which had already shown that a team of short-context agents can outperform a frontier long-context model, but replaces LongAgent's parallel leader/member fan-out with a *sequential* worker chain — each worker reads its own segment while receiving the accumulated findings of its predecessor, so reading and reasoning interleave rather than being split into retrieve-then-aggregate.** A manager agent then synthesizes the final worker's output into the answer. Because each agent is assigned only a short context, the mid-context focus degradation is avoided by construction. Across question answering, summarization, and code completion, CoA improves by up to 10% over RAG, Full-Context, and multi-agent LLM baselines.

## Progression
- **prev** [LongAgent: Scaling Language Models to 128k Context through Multi-Agent Collaboration](240218_LongAgent_Scaling_Language_Models_128k_Context_Multi_Agent_Collaboration.md) · 240218 — CoA replaces LongAgent parallel leader/member fan-out with a sequential worker chain + manager
- **prev** [Lost in the Middle: How Language Models Use Long Contexts](230706_lost_in_the_middle.md) · 230706 — CoA eliminates the neglected-middle condition by construction; beats Full-Context even when input fits
- **prev** [Extending Context Window via Positional Interpolation](230627_position_interpolation.md) · 230627 — CoA is inference-time orchestration, no context-extension training, model-agnostic
- **next** [LSTM-MAS: A Long Short-Term Memory Inspired Multi-Agent System for Long-Context Understanding](260117_LSTM_MAS_Multi_Agent_Long_Context.md) · 260117 — LSTM-MAS adds LSTM-style gating agents to CoA simple pass-through chain

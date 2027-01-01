# Single-Agent LLMs Outperform Multi-Agent Systems on Multi-Hop Reasoning Under Equal Thinking Token Budgets

**Source** arXiv · 2026-04-02 · [original](https://arxiv.org/abs/2604.02460) · Dat Tran, Douwe Kiela — both **Stanford University**
**Difficulty** L2 · **Verdict** CORE

## Abstract

Multi-agent LLM systems (MAS) are frequently reported to improve performance, but these gains are often confounded by increased test-time compute. This paper presents an information-theoretic argument grounded in the Data Processing Inequality, showing that under a fixed reasoning token budget and perfect context utilization, single-agent systems (SAS) are more information-efficient and therefore superior. This perspective predicts that MAS becomes competitive when a single agent's effective context utilization degrades or when more compute is used. Comparing multiple MAS architectures against SAS under matched budgets across three model families (Qwen3, DeepSeek-R1-Distill-Llama, Gemini 2.5), the authors find that once reasoning tokens are held equal, SAS consistently matches or surpasses MAS on multi-hop reasoning tasks. They also identify significant artifacts that inflate MAS performance in API-based budget control (especially Gemini 2.5) and in standard benchmarks.

## Progression
- **prev** [Read vs Write: The Multi-Agent Split Debate (4-post arc, 2025-06)](250616_blog_read_vs_write_multi_agent_split_debate.md) · 250616 — controls away the token-scaling justification this post relays; DPI gives SAS >= MAS at equal thinking-token budgets
- **next** [When Do Multi-Agent Systems Help? An Information Bottleneck Perspective](260717_Paper_When_Do_Multi_Agent_Systems_Help_Information_Bottleneck_Perspective.md) · 260717

# Two Experiments We Need to Run on AI Agent Compaction

**Source** Individual · 2025-08-30 · [original](https://jxnl.co/writing/2025/08/30/context-engineering-compaction/) · Jason Liu (jxnl.co)
**Difficulty** L3 · **Verdict** CORE

## Summary
- Likening in-context learning to gradient descent, the post reframes compaction as a momentum term preserving the gradient direction that led to success, not as mere fact storage.
- It is a research agenda, not a result: neither proposed experiment has been run, the gradient-descent premise is borrowed and conditional, and every finding is a hypothesis.
- The two proposals are momentum testing — does compaction timing change success rates — and trajectory observability, repurposing compaction prompts into per-trajectory diagnostics.

## Progression
Rather than deciding *which thread* pays for token-heavy work by isolating it into a separate worker, this post keeps the work on one thread and asks when and how to compress it, arguing compaction is a momentum term preserving the gradient direction of in-context learning rather than mere token savings, and proposing two experiments (compaction timing, trajectory observability) to measure that.

- **next** [Self-Compacting Language Model Agents](260622_Paper_Self_Compacting_Language_Model_Agents.md) · 260622 — fixed-threshold compaction this self-determined approach supersedes
- **next** [Context Management for Deep Agents](260128_Context_Management_For_DeepAgents.md) · 260128
- **next** [The Limit in the Loop](260204_Limit_In_The_Loop.md) · 260204
- **next** [Continual Learning in Token Space](251211_Continual_Learning_In_Token_Space.md) · 251211
- **next** [Autonomous context compression](260311_blog_langchain_autonomous_context_compression.md) · 260311
- **rival** [Recursive Language Models](251231_Recursive_Language_Models.md) · 251231 — Lossy compression (compaction) vs a lossless symbolic approach
- **rival** [Continual Learning for Long-Running Agents: Agents That Keep Getting Better](260630_Blog_Continual_Learning_For_Long_Running_Agents_Prime_Intellect.md) · 260630 — opposite prescription on compaction: this paper defends compaction as a useful 'momentum term'; the talk says every compaction loses the agent, so design to avoid it (use RLM delegation)

# Context Management for Deep Agents

**Source** LangChain · 2026-01-28 · [original](https://blog.langchain.com/context-management-for-deepagents/) · Chester Curme, Mason Daugherty (LangChain)
**Difficulty** L2 · **Verdict** CORE

## Summary
- The Deep Agents SDK answers context rot in long-running agents with three compression techniques that fire at different frequencies rather than on one shared threshold.
- They are large tool-output offloading, large tool-input offloading, and summarization — escalating from provably redundant relocation to lossy compression only as a last resort.
- A matching evaluation methodology comes with them: threshold stress testing, needle-in-the-haystack recall, and goal-drift monitoring after a forced summarization.

## Progression
Building on the compaction experiments of [Two Experiments on AI Agent Compaction](250830_Context_Engineering_Compaction.md), and in the context where [Continual Learning in Token Space](251211_Continual_Learning_In_Token_Space.md) formalized the agent as (θ, C) and laid the theoretical foundation for learning in token space, this presents a framework-level systematic solution in the Deep Agents SDK: tool-response offloading and summarization.

- **prev** [Effective Context Engineering for AI Agents](250929_Effective_Context_Engineering_For_AI_Agents.md) · 250929
- **prev** [Stop Saying RAG Is Dead](250712_Stop_Saying_RAG_Is_Dead.md) · 250712
- **prev** [Two Experiments on AI Agent Compaction](250830_Context_Engineering_Compaction.md) · 250830
- **prev** [Rethinking RAG Architecture for the Age of Agents](250911_Rethinking_RAG_Architecture_For_The_Age_Of_Agents.md) · 250911
- **prev** [Continual Learning in Token Space](251211_Continual_Learning_In_Token_Space.md) · 251211
- **prev** [Context Engineering for Agents](250702_Context_Engineering_LangChain.md) · 250702
- **prev** [Dynamic Context Discovery](260106_Dynamic_Context_Discovery.md) · 260106
- **next** [The Limit in the Loop](260204_Limit_In_The_Loop.md) · 260204
- **next** [Autonomous context compression](260311_blog_langchain_autonomous_context_compression.md) · 260311
- **next** [Continual learning for AI agents](260405_blog_langchain_continual_learning_ai_agents.md) · 260405

# Autonomous context compression

**Source** LangChain · 2026-03-11 · [original](https://blog.langchain.com/autonomous-context-compression/) · LangChain
**Difficulty** L2 · **Verdict** CORE

## Summary
- The Deep Agents SDK gets a tool that lets the model compress its own context window, replacing a fixed 85%-utilization trigger with the agent's own judgment of when the moment is right.
- The mechanism is unchanged — same middleware, same 10% retention — so only the trigger moves, which isolates *timing* as the independent variable.
- It is a bitter-lesson bet posed as a question, not a result: no numbers anywhere, and on terminal-bench-2 the agent never invoked the tool at all.

## Progression
After [Context Management for Deep Agents](260128_Context_Management_For_DeepAgents.md) presented three framework-level compression techniques — tool-output offloading, input offloading, and summarization — based on a fixed 85% threshold, this post proposes the next step: delegating the timing of compression itself to the agent. It points out the limitation of a fixed threshold (compression firing inappropriately in the middle of a complex refactor) and shifts to an approach where the agent recognizes task boundaries and autonomously decides when to compress.

- **prev** [Context Engineering for Agents](250702_Context_Engineering_LangChain.md) · 250702
- **prev** [Two Experiments on AI Agent Compaction](250830_Context_Engineering_Compaction.md) · 250830
- **prev** [Context Management for Deep Agents](260128_Context_Management_For_DeepAgents.md) · 260128
- **next** [Continual learning for AI agents](260405_blog_langchain_continual_learning_ai_agents.md) · 260405

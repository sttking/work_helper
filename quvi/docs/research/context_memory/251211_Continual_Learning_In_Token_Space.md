# Continual Learning in Token Space

**Source** Letta · 2025-12-11 · [original](https://www.letta.com/blog/continual-learning) · Letta
**Difficulty** L3 · **Verdict** CORE

## Summary
- The post's own one-line thesis: "updates to learned context, not weights, should be the primary mechanism for LLM agents to learn from experience."
- It views the agent as (θ, C) — weights plus context — and makes C the learning target, after decades of weight-space continual learning failed to reach deployment.
- Token-space memory is interpretable, portable across model generations, and version-controllable like a text file, which is the whole case for preferring it.

## Progression
Building on the foundation where [Two Experiments on AI Agent Compaction](250830_Context_Engineering_Compaction.md) likens compaction to the momentum term of gradient descent and opens up a learning-preservation lens, this piece formalizes the agent as (θ, C), systematically argues for the interpretability, portability, and controllability of token-space learning, and even proposes an implementation roadmap of sleep-time compute and token-to-weight distillation.

- **prev** [Context Engineering for AI Agents: Lessons from Building Manus](250718_Context_Engineering_Manus.md) · 250718
- **prev** [Two Experiments on AI Agent Compaction](250830_Context_Engineering_Compaction.md) · 250830
- **next** [Context Management for Deep Agents](260128_Context_Management_For_DeepAgents.md) · 260128
- **next** [The Limit in the Loop](260204_Limit_In_The_Loop.md) · 260204
- **next** [Reimagining LLM Memory: Using Context as Training Data Unlocks Models That Learn at Test-Time](260109_blog_nvidia_ttt_e2e_reimagining_llm_memory.md) · 260109
- **next** [Continual learning for AI agents](260405_blog_langchain_continual_learning_ai_agents.md) · 260405
- **rival** [The next big breakthrough will be AIs learning on the job](../foundations/260626_Blog_The_Next_Big_Breakthrough_Will_Be_AIs_Learning_On_The_Job.md) · 260626 — Where continual learning lives — token/context space vs OPSD weight updates
- **rival** [Rich Sutton and Khurram Javed: Why AI Models Stop Learning, and How to Start It Again](../foundations/260818_Blog_Why_AI_Models_Stop_Learning_And_How_To_Start_It_Again_Sutton_Javed.md) · 260818 — Continual learning in context — the position Sutton rules out by definition since weights never change
- **peer** [Memory and Continual Learning: Engram's Dan Biderman and Jessy Lin](260624_Blog_Memory_And_Continual_Learning_Engram_Dan_Biderman_Jessy_Lin.md) · 260624

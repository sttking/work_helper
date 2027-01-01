# Your harness, your memory

**Source** LangChain · 2026-04-11 · [original](https://blog.langchain.com/your-harness-your-memory/) · Harrison Chase (LangChain)
**Difficulty** L2 · **Verdict** CORE

## Summary
- Now that the harness is the dominant pattern for building agents, memory is not something you plug into it — it is an inseparable component of the harness itself.
- Three closed-harness paths turn memory into vendor lock-in: a stateful provider API, a closed harness, and the whole harness sitting behind an API.
- Accumulated personalization then makes model switching expensive, so ownership requires an open-source, model-agnostic harness with database plugins and self-hosting.

## Progression
[「Harness Engineering」](../agent_engineering/250801_Harness_Engineering.md) established the concept of the agent harness, and [「From Raw Interaction to Reusable Knowledge: Rethinking Memory for AI Agents」](260310_blog_microsoft_research_plugmem_rethinking_memory.md) proposed a structure for refining memory from raw interaction into reusable knowledge. This post reframes that harness-memory relationship through the lens of ownership and lock-in, analyzing the mechanism by which a closed harness's memory creates vendor dependence and presenting the open harness as an alternative.

- **prev** [Harness Engineering](../agent_engineering/250801_Harness_Engineering.md) · 250801
- **prev** [Context Engineering for Agents](250702_Context_Engineering_LangChain.md) · 250702
- **prev** [From Raw Interaction to Reusable Knowledge: Rethinking Memory for AI Agents](260310_blog_microsoft_research_plugmem_rethinking_memory.md) · 260310
- **prev** [Continual learning for AI agents](260405_blog_langchain_continual_learning_ai_agents.md) · 260405
- **peer** [Improving Agents is a Data Mining Problem](../agent_engineering/260707_Blog_Improving_Agents_Is_A_Data_Mining_Problem.md) · 260707

# From Token Streams to Agent Streams

**Source** LangChain · 2026-05-21 · [original](https://www.langchain.com/blog/token-streams-to-agent-streams) · Christian Bromann, Nick Hollon (LangChain)
**Difficulty** L3 · **Verdict** CORE

## Summary

- The single token stream of the chat era does not survive the agent era: LangChain's V3 protocol replaces it with typed channels crossed with namespaces that locate each event in the agent tree.
- Developers stop parsing protocol events — a projection API hands back typed content blocks, and transformers derive domain-specific custom channels on top of them.
- Subscriptions scoped by channel, namespace and depth keep a large agent tree off the wire, and ordering metadata lets a long-running run survive a browser refresh.

## Progression
Building on the flow where [Building Effective Agents (241219)](241219_Building_Effective_Agents.md) → [Harness Engineering (250801)](250801_Harness_Engineering.md) established model+harness and [From Traces to Insights (260120)](../agent_evaluation/260120_blog_from_traces_to_insights_langchain.md)·「Evaluating Skills (260305)」 lifted the trace/eval surface into LangSmith, this post advances one step further by redesigning the wire surface of an agent run into a typed channel × namespace protocol. It is the client-side protocol piece that pairs with the same LangChain May release wave — 「Deep Agents v0.6 (260513)」 naming "Streaming v3, Delta Channels" as a v0.6 feature, and LangSmith Sandboxes GA (260513)·「Runtime Behind Production Deep Agents (260420)」 bringing the hosted runtime to GA. Exposing the subagent as first-class is the same progression as the manager+custom agent split in 「Notion Token Town (260415)」.

- **prev** [Building Effective Agents](241219_Building_Effective_Agents.md) · 241219
- **prev** [Harness Engineering](250801_Harness_Engineering.md) · 250801
- **prev** [From Traces to Insights: Understanding Agent Behavior at Scale](../agent_evaluation/260120_blog_from_traces_to_insights_langchain.md) · 260120

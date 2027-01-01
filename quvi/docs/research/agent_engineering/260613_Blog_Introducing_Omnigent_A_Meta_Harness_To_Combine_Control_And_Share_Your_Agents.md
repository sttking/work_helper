# Introducing Omnigent: A Meta-Harness to Combine, Control and Share Your Agents

**Source** Databricks · 2026-06-13 · [original](https://www.databricks.com/blog/introducing-omnigent-meta-harness-combine-control-and-share-your-agents) · Matei Zaharia, Kasey Uhlenhuth, Corey Zumar (Databricks)
**Difficulty** L3 · **Verdict** CORE

## Summary

- Databricks proposes a meta-harness: a layer sitting on top of the agent harnesses you already run, turning them into interoperable parts rather than the thing you build inside.
- The abstraction holds because every harness has the same external contract — messages and files in, a text stream and tool calls out — so one wrapper absorbs the differences between them.
- That layer then carries what no single harness can: stateful contextual policy, a network-intercepting sandbox that hides secrets from the agent, and sessions shared by URL for live human steering.

## Progression
This piece is a sequel that *stacks one more layer of abstraction* onto the harness-engineering progression. Omnigent's delta is that it redefines agent composition, governance, and collaboration as a ***cross-harness* problem rather than a problem within a single harness**, and solves it by placing an abstraction layer on top. On the governance side, where 「LangSmith LLM Gateway: runtime governance built into the agent lifecycle (260513)」 inserted policy and quota into the LLM-call path (base_url proxy), Omnigent extends a stateful policy to the *entire harness execution* rather than the LLM call. And where 「Cortex Code Expands: One Governed Agent for Your Entire Data Stack」 (260421, since removed from the collection) spread *one vendor's* governed agent across multiple platforms, Omnigent binds multiple harnesses under a single governance plane *vendor-neutrally*.

- **next** [How Databricks Uses AI to Accelerate Incident Investigation](260824_Blog_How_Databricks_Uses_AI_To_Accelerate_Incident_Investigation.md) · 260824
- **peer** [Queen-Bee Agents: A BeeSpec-Centered Architecture for Governed Enterprise MCP Orchestration](260604_Paper_Queen_Bee_Agents_BeeSpec_Centered_Architecture_Governed_Enterprise_MCP_Orchestration.md) · 260604

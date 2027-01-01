# Building monday.com Sidekick: why capable agents need more than just tools

**Source** monday.com (LangChain blog) · 2026-08-11 · [original](https://www.langchain.com/blog/building-monday-com-sidekick-why-capable-agents-need-more-than-just-tools) · Omri Bruchim, AI Engineering Group Lead at monday.com (published on the LangChain blog)
**Difficulty** L2 · **Verdict** KEEP

## Summary

- monday.com replaced a single general-purpose agent with a seven-layer system after finding that adding tools made the agent less capable, not more.
- Permissions are treated as an architectural requirement rather than a safety filter: the accessible set is filtered before retrieval, not after.
- The delegation rule is bounded operations → tools, specialized reasoning → subagents, intermediate artifacts → sandboxes.

## Progression
This attaches to the tool-surface-minimization thread (Tool/API optimization ∪ AA-ToolSelect) crossed with AA-ProdEngineering. The nearest priors are [「The 100-Tool Agent Is a Trap」](../context_memory/260628_Blog_The_100_Tool_Agent_Is_A_Trap.md) (inbound 11 — the same claim *with* the benchmark behind it), [「We Removed 80% of Tools」](251222_We_Removed_80_Percent_Of_Tools.md) (the less-is-more origin), and 「Why Fleet Has Both General Purpose Chat and Specialized Agents」 (itself already scored Novelty=N for scoped tools plus subagent context isolation).

The claim-level delta is absent: this is a new customer instance of an established claim, and it reports **zero measurement**. Its only fresher element is **permission-aware retrieval as a first-class layer** in a multi-tenant workspace, which is asserted rather than specified. Neighbour saturation is dense ([The 100-Tool Agent Is a Trap](../context_memory/260628_Blog_The_100_Tool_Agent_Is_A_Trap.md) inbound 11). As a series it is the nth LangChain-published customer case study after Fleet (260616) and [Stripe Knowledge AI](260803_Blog_How_Stripe_Built_Their_Knowledge_AI_Platform_Company_Wide_AI_Agent_On_Deep_Agents.md) — same-organization thesis repetition, which independently caps it at **KEEP**.

- **prev** [The 100-Tool Agent Is a Trap](../context_memory/260628_Blog_The_100_Tool_Agent_Is_A_Trap.md) · 260628 — the same more-tools-reverses-capability claim, with the benchmark this post lacks
- **prev** [We Removed 80% of Our Agent's Tools](251222_We_Removed_80_Percent_Of_Tools.md) · 251222 — the less-is-more origin; tiled discovery is the hide-not-delete variant
- **peer** [How Stripe Built their Knowledge AI Platform: A Company-Wide AI Agent on Deep Agents, Live in 1 Week](260803_Blog_How_Stripe_Built_Their_Knowledge_AI_Platform_Company_Wide_AI_Agent_On_Deep_Agents.md) · 260803

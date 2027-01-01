# How Stripe Built their Knowledge AI Platform: A Company-Wide AI Agent on Deep Agents, Live in 1 Week

**Source** LangChain · 2026-08-03 · [original](https://www.langchain.com/blog/how-stripe-built-their-knowledge-ai-platform-on-deep-agents) · Sofia Sulikowski (LangChain), on Stripe's **Kai** platform
**Difficulty** L3 · **Verdict** CORE

## Summary

- Stripe built Kai, a company-wide internal knowledge agent, on LangChain's Deep Agents — the first version by one engineer in one week.
- Its answer to a 500-tool, 1,000-skill surface is organizational rather than technical: federate skill ownership across teams, and gate tool loading through skill selection.
- Adoption inverts the usual assumption, with non-technical functions leading, and the binding limit is measured rather than assumed at 150+ skills in context.

## Progression
This extends the Deep Agents case-study line with the first installment reporting a *governance* answer rather than a harness answer. 「How we built LangChain's GTM Agent」 established the pattern — a company running an internal Deep Agents deployment on its own work and publishing the architecture — and [「How we built an internal data analytics agent」](../nl2sql/260619_Blog_How_We_Built_An_Internal_Data_Analytics_Agent.md) narrowed it to the analytics case, where the agent's job is to answer data questions against internal sources. Both describe deployments where the tool surface is small enough to be authored and reasoned about centrally. [「The 100-Tool Agent Is a Trap」](../context_memory/260628_Blog_The_100_Tool_Agent_Is_A_Trap.md) named the ceiling those deployments were approaching: past roughly a hundred tools, selection quality degrades and more tools make the agent worse. This post supplies production evidence one order of magnitude beyond that argument — 500+ tools and 1,000+ skills, with the degradation threshold observed at 150+ skills in context — and answers it not by pruning but by **federating ownership across 100+ teams and gating tool context through skill selection**, which is the organizational move none of the prior installments make.

- **empirical_backup** [The 100-Tool Agent Is a Trap](../context_memory/260628_Blog_The_100_Tool_Agent_Is_A_Trap.md) · 260628
- **peer** [How we built an internal data analytics agent](../nl2sql/260619_Blog_How_We_Built_An_Internal_Data_Analytics_Agent.md) · 260619 · 260605 · [Building monday.com Sidekick: why capable agents need more than just tools](260811_Blog_Building_Monday_Com_Sidekick_Why_Capable_Agents_Need_More_Than_Just_Tools.md) · 260811
- **see also** [Don't Ship Skills Without Evals — Philipp Schmid, Google DeepMind](260714_Blog_Dont_Ship_Skills_Without_Evals.md) · 260714
- **theoretical_motivation** [How Agent Skills Fail under Long Contexts: A White-Box Study in Code Auditing](260720_Paper_How_Agent_Skills_Fail_Under_Long_Contexts_White_Box_Study_In_Code_Auditing.md) · 260720

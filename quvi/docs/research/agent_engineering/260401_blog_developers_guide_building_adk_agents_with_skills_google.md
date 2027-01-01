# Developer's Guide to Building ADK Agents with Skills

**Source** Google · 2026-04-01 · [original](https://developers.googleblog.com/developers-guide-to-building-adk-agents-with-skills/) · Lavi Nigam, Shubham Saboo (Google)
**Difficulty** L2 · **Verdict** CORE

## Summary

- Google's ADK ships skills through a SkillToolset whose default is progressive disclosure: metadata always resident, instructions and resources pulled only when the agent asks for them.
- Layering skill knowledge as L1/L2/L3 cuts always-on token cost by up to ~90% against a monolithic prompt, so adding skills stops being a context-budget decision.
- Four patterns ladder from Inline to File-based to External to a Skill Factory meta-skill that writes new spec-compliant skills at runtime — self-extension, priced in review.

## Progression
This post is the latest installment in a series of practical implementation guides for the agent skill ecosystem. If Anthropic's [Equipping agents for the real world with Agent Skills (260301)](260301_blog_equipping_agents_agent_skills_anthropic.md) established the concepts of the agentskills.io standard and SKILL.md-file-based progressive disclosure, and Google's [Closing the Knowledge Gap with Agent Skills (260325)](260325_blog_closing_knowledge_gap_agent_skills_google.md) empirically demonstrated skill effectiveness in the Gemini API domain (28%→96.6%), then this post **presents four implementation patterns with code at the concrete SDK level of the ADK SkillToolset**. The deferred loading and 85% token savings presented in Anthropic's [Introducing advanced tool use (251124)](251124_blog_advanced_tool_use_anthropic.md) correspond directly to this post's progressive disclosure L1/L2/L3 layers.

- **prev** [Introducing advanced tool use on the Claude Developer Platform](251124_blog_advanced_tool_use_anthropic.md) · 251124
- **prev** [Equipping agents for the real world with Agent Skills](260301_blog_equipping_agents_agent_skills_anthropic.md) · 260301
- **prev** [Closing the Knowledge Gap with Agent Skills](260325_blog_closing_knowledge_gap_agent_skills_google.md) · 260325
- **next** [Contractual Skills: A GovernSpec Design Framework for Enterprise AI Agents](260521_Contractual_Skills_GovernSpec_Design_Framework_Enterprise_AI_Agents.md) · 260521

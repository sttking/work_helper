# Revamping Skills in Deep Agents

**Source** LangChain · 2026-10-07 · [original](https://www.langchain.com/blog/revamping-skills-in-deep-agents) · Sydney Runkle
**Difficulty** L2 · **Verdict** CORE

## Summary
- Tools can be bound to a skill and stay out of context until the skill is read, so the agent always reads usage instructions before it can call the tool.
- On models that accept tools mid-conversation, bound tools and pinned skills arrive as new messages, which keeps the cached prompt prefix intact.
- Apps can pin a skill the user names so it loads before the first call, and can reload the skill library mid-thread at the cost of one cache miss.

## Progression
[「Introducing advanced tool use on the Claude Developer Platform」(251124)](251124_blog_advanced_tool_use_anthropic.md) put tool schemas behind a search call so a large tool set need not sit in context, and [「Equipping agents for the real world with Agent Skills」(260301)](260301_blog_equipping_agents_agent_skills_anthropic.md) gave skills three-stage progressive disclosure while leaving tools outside the mechanism. On the Deep Agents release line, [「Deep Agents v0.7」(260729)](260729_Blog_Deep_Agents_v0_7.md) cut the prompt prose that duplicated tool schemas; this post takes the next step and moves the schemas themselves out of the prompt until the skill that explains them is read, with pinned skills for the case where that read must precede the first call and an in-thread library reload for the case where the library changes mid-thread — on providers that accept tools mid-conversation the additions arrive as new messages, so the cached prefix survives. Within AA-SkillLibrary-Ops it supplies the harness-side mechanics that [「AI-Native Organisations Run on Skills: How to Structure and Scale Them — Imad Touil, QuantumBlack」(260828)](260828_Blog_AI_Native_Organisations_Run_On_Skills_Imad_Touil_QuantumBlack.md) only specified as platform requirements — binding, pinning and reload for a library of fifty-plus skills — and leaves the packaging boundary, [「Agent Plugins Specification 1.0.0」(260806)](260806_Blog_Agent_Plugins_Specification_1_0_0.md), untouched.

- **prev** [Equipping agents for the real world with Agent Skills](260301_blog_equipping_agents_agent_skills_anthropic.md) · 260301 — progressive disclosure extended from the skill body to the tool schemas bound to it: a tool enters context only after its skill is read
- **prev** [Introducing advanced tool use on the Claude Developer Platform](251124_blog_advanced_tool_use_anthropic.md) · 251124 — Tool Search defers schemas behind a search call; here deferral is keyed to a skill read and injected mid-conversation so the cache prefix survives
- **prev** [Deep Agents v0.7](260729_Blog_Deep_Agents_v0_7.md) · 260729 — the next Deep Agents installment: v0.7 cut prompt prose duplicating schemas, this moves the schemas out of the prompt until a skill asks for them
- **prev** [AI-Native Organisations Run on Skills: How to Structure and Scale Them — Imad Touil, QuantumBlack](260828_Blog_AI_Native_Organisations_Run_On_Skills_Imad_Touil_QuantumBlack.md) · 260828 — the harness-side mechanics for the catalog-plus-pull platform QuantumBlack specified: per-skill tool binding, pinned skills, in-thread reload
- **see also** [Agent Plugins Specification 1.0.0](260806_Blog_Agent_Plugins_Specification_1_0_0.md) · 260806

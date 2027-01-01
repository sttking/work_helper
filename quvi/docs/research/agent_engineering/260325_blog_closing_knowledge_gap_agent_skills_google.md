# Closing the Knowledge Gap with Agent Skills

**Source** Google Developers Blog · 2026-03-25 · [original](https://developers.googleblog.com/closing-the-knowledge-gap-with-agent-skills/) · Philipp Schmid, Mark McDonald (Google DeepMind / Developer Relations)
**Difficulty** L2 · **Verdict** CORE

## Summary

- A model's frozen training data is a context problem, not a capability one: a lightweight skill took current-SDK code generation from 28.2% to 96.6% on `gemini-3.1-pro-preview`.
- The win comes from pointing at the source of truth rather than copying it — the skill ships documentation entry points plus a `fetch_url` tool, so freshness is retrieved, not frozen.
- Reasoning ability scales how large the win is, not whether there is one, and the metric is SDK currency rather than code correctness — a narrower claim than the headline number suggests.

## Progression
[“Equipping agents for the real world with Agent Skills”](260301_blog_equipping_agents_agent_skills_anthropic.md) defined the SKILL.md · progressive-disclosure-based Agent Skill mechanism as a standard; “LangChain Skills” (260304) showed a quantitative case of skills raising a coding agent's success rate from 25%→95%; and 「Tips for Using Agent Skills」 presented authoring discipline such as evaluation-driven development and description optimization. This post instantiates that line as **an empirical case of closing a specific domain's (Gemini API) knowledge-cutoff problem with a skill** — delivering the latest documentation and per-SDK sample code in a structured form to raise accuracy from 28%→96.6%, while adding an important constraint on agent skill design (the target model's reasoning level) with the finding that the effect is maximized only on the latest reasoning-capable models and is negligible on older models.

- **prev** [Equipping agents for the real world with Agent Skills](260301_blog_equipping_agents_agent_skills_anthropic.md) · 260301
- **next** [Developer's Guide to Building ADK Agents with Skills](260401_blog_developers_guide_building_adk_agents_with_skills_google.md) · 260401
- **next** [Do Personalized Skills Help Coding Agents? An Empirical Study of Developer Interaction Histories](260810_Paper_Do_Personalized_Skills_Help_Coding_Agents_An_Empirical_Study_Of_Developer_Interaction_Histories.md) · 260810 — skill artifact established as hand-authored capability transfer; this moves the source to observed interaction history and reports a null result

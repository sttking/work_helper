# Equipping agents for the real world with Agent Skills

**Source** Anthropic · 2026-03-01 · [original](https://www.anthropic.com/engineering/equipping-agents-for-the-real-world-with-agent-skills) · Anthropic (Barry Zhang, Keith Lazuka, Mahesh Murag)
**Difficulty** L2 · **Verdict** CORE

## Summary
- Agent Skills package domain expertise as a plain filesystem directory: a `SKILL.md` with YAML name/description, plus optional scripts, references, and assets the agent reads or runs.
- Progressive disclosure keeps that cheap — metadata preloaded at startup, the body loaded on trigger, bundled resources explored only when needed — so a skill's context is effectively unbounded.
- MCP is the plumbing that says which tools exist; Skills are the procedural memory for how to use them well. Complementary, and released as an open standard.

## Progression
[Building Effective Agents](241219_Building_Effective_Agents.md) established the conceptual framework of the augmented LLM and the agent loop and put forward the principle that tool design deserves as much investment as HCI. "How We Build Effective Agents" laid out the three elements of environment-tools-system prompt and the future direction of self-evolving tools. After 「Building Agents with Model Context Protocol」 explained the standard for tool access via MCP, this post — by the same team (co-authored by Barry Zhang and Mahesh Murag) — **proposes Agent Skills as a complementary layer to MCP**, fleshing out how to package not tool access but tool usage (procedural memory) on a filesystem basis.

- **prev** [Building Effective Agents](241219_Building_Effective_Agents.md) · 241219
- **prev** [Effective Harnesses for Long-Running Agents](251126_Effective_Harnesses_For_Long_Running_Agents.md) · 251126
- **next** Progressive disclosure by manual exposure -> automatic selection by a token-budget router
- **next** [A Framework for Evaluating Agentic Skills at Scale](../agent_evaluation/260616_Paper_A_Framework_For_Evaluating_Agentic_Skills_At_Scale.md) · 260616 — Equipping Agents = authoring/exposing SKILL.md → this paper = large-scale evaluation over 500 skills x 19 models
- **next** [Building Great Agent Skills: The Missing Manual](260629_Blog_Building_Great_Agent_Skills_The_Missing_Manual.md) · 260629 — the Agent Skills format + 3-stage progressive disclosure his rubric refines
- **next** [Closing the Knowledge Gap with Agent Skills](260325_blog_closing_knowledge_gap_agent_skills_google.md) · 260325
- **next** [Developer's Guide to Building ADK Agents with Skills](260401_blog_developers_guide_building_adk_agents_with_skills_google.md) · 260401
- **next** [Contractual Skills: A GovernSpec Design Framework for Enterprise AI Agents](260521_Contractual_Skills_GovernSpec_Design_Framework_Enterprise_AI_Agents.md) · 260521
- **next** [SkillComposer: Learning to Evolve Agent Skills for Specification and Generalization](260605_SkillComposer_Learning_To_Evolve_Agent_Skills_For_Specification_And_Generalization.md) · 260605
- **next** [Building scalable AI agents with modular prompt transpilation](260716_Blog_Building_Scalable_AI_Agents_With_Modular_Prompt_Transpilation.md) · 260716 — progressive-disclosure origin (Agent Skills) this build-discipline post extends
- **next** [Don't Ship Skills Without Evals — Philipp Schmid, Google DeepMind](260714_Blog_Dont_Ship_Skills_Without_Evals.md) · 260714 — AA-4 skills line: Equipping defined the progressive-disclosure mechanism this eval-discipline capstone builds atop
- **next** [Building a Better LiteParse Skill with Evals](260615_Blog_Building_A_Better_Liteparse_Skill_With_Evals.md) · 260615 — defined the progressive-disclosure skill mechanism
- **next** [Memory and dreaming for self-learning agents](../context_memory/260508_Blog_Memory_And_Dreaming_For_Self_Learning_Agents.md) · 260508 — the design template being reapplied — lightweight spec plus a substrate the model manages itself; skills recast here as procedural memory
- **next** [Agent Plugins Specification 1.0.0](260806_Blog_Agent_Plugins_Specification_1_0_0.md) · 260806 — the Agent Skills format this spec wraps by reference and never modifies
- **empirical_backup** [Declarative Skills for AI Agents in Knowledge-Grounded Tool-Use Workflows](260605_Paper_Declarative_Skills_For_AI_Agents_In_Knowledge_Grounded_Tool_Use_Workflows.md) · 260605

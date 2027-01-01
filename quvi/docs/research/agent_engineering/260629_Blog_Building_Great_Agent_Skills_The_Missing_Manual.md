# Building Great Agent Skills: The Missing Manual

**Source** AI Hero (Matt Pocock, AI Engineer talk) · 2026-06-29 · [original](https://www.youtube.com/watch?v=UNzCG3lw6O0) · Matt Pocock (AI Hero / aihero.dev — creator of the "mattpocockuk" skills repo; talk recorded for the AI Engineer World's Fair, "AI Engineer" channel)
**Difficulty** L2 · **Verdict** KEEP

## Summary
- A practitioner rubric for escaping "skill hell" — skills are abundant, but there is no shared way to tell a good one from a bad one or to improve the one you have.
- The checklist has four parts: trigger (user- vs model-invoked), structure (steps plus reference), steering (leading words), and pruning (duplication, sediment, no-ops).
- The organizational version is the harder problem — turning a company's operating procedures into something an agent can actually do.

## Progression
This is the applied authoring rubric layered on the collection's **Agent Skills** foundation. It refines the format defined in [「Equipping agents for the real world with Agent Skills」](260301_blog_equipping_agents_agent_skills_anthropic.md) (Anthropic) — Pocock's "description → context pointer → skill.md → external reference" is exactly a practitioner's discipline over Anthropic's three-stage **progressive disclosure** (metadata → SKILL.md body → bundled resources), and his user-vs-model-invocation framing sharpens the "which skills preload their description" question that progressive disclosure raises. It is a direct peer of the authoring walkthrough 「Full Walkthrough: Writing & Using Skills — Nick Nisi and Zack Proser」 (constraints-over-instructions, description-as-routing, progressive disclosure) and of the "small skills replace code" thesis in 「Replacing 12K LoC with a 200 LoC Skill — David Gomes, Cursor」 — his "make `skill.md` as small as possible" is the same lever. His discussion of *whether skills need evals* sits opposite two eval-centric peers he is implicitly arguing with: 「Skill Issue: How We Used AI to Make Agents Actually Good at Supabase」 (domain skills hardened by evals) and [「A Framework for Evaluating Agentic Skills at Scale」](../agent_evaluation/260616_Paper_A_Framework_For_Evaluating_Agentic_Skills_At_Scale.md) — Pocock's claim is that user-invocation *removes the class of problem* (did the skill fire?) those eval frameworks exist to measure.

- **prev** [Equipping agents for the real world with Agent Skills](260301_blog_equipping_agents_agent_skills_anthropic.md) · 260301 — the Agent Skills format + 3-stage progressive disclosure his rubric refines
- **prev** [Building a Better LiteParse Skill with Evals](260615_Blog_Building_A_Better_Liteparse_Skill_With_Evals.md) · 260615 — no-op-deletion tests = static counterpart to this post's trace-driven rule removal
- **next** [Building scalable AI agents with modular prompt transpilation](260716_Blog_Building_Scalable_AI_Agents_With_Modular_Prompt_Transpilation.md) · 260716 — skill-authoring craft; this adds the compiler/build-target layer beneath it
- **peer** [A Framework for Evaluating Agentic Skills at Scale](../agent_evaluation/260616_Paper_A_Framework_For_Evaluating_Agentic_Skills_At_Scale.md) · 260616 · [Don't Ship Skills Without Evals — Philipp Schmid, Google DeepMind](260714_Blog_Dont_Ship_Skills_Without_Evals.md) · 260714
- **see also** [AI-Native Organisations Run on Skills: How to Structure and Scale Them — Imad Touil, QuantumBlack](260828_Blog_AI_Native_Organisations_Run_On_Skills_Imad_Touil_QuantumBlack.md) · 260828

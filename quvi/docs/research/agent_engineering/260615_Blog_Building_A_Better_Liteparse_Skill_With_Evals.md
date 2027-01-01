# Building a Better LiteParse Skill with Evals

**Source** LlamaIndex · 2026-06-15 · [original](https://www.llamaindex.ai/blog/building-a-better-liteparse-skill-with-evals) · Clelia Astra Bertelli (LlamaIndex)
**Difficulty** L3 · **Verdict** CORE

## Summary
- Eval-driven iteration run to completion on one real skill, and the optimized version comes out better and cheaper at once: answer quality 46.47 → 56.67, cost per question −37%.
- The traces, not the scores, drove every iteration — no aggregate metric would have surfaced the 9× re-parse of a single PDF or the serial grep/sed lookup loop.
- The finding the authors did not anticipate: two prudent-sounding guidance rules each *added* API round-trips. "Optimize for total turns, not per-command tidiness."

## Progression
This sits on the `agent_engineering` skills line (progression AA-4: skills mechanism → authoring tips → eval discipline) and is the first entry on it to report **what an eval loop actually finds** rather than arguing *that* skills need evals. Where [「Equipping agents with Agent Skills」](260301_blog_equipping_agents_agent_skills_anthropic.md) defined the progressive-disclosure mechanism and 「Tips for Using Agent Skills」 first named evaluation-driven development, and where the 「Skill Issue: How We Used AI to Make Agents Actually Good at Supabase」 workshop established the with/without ablation + LLM-as-judge protocol, all three prescribe the *discipline*. This post runs the discipline to completion on a single skill and reports the residue: guidance wording has non-obvious costs, and the cost model of a skill is not where you would look for it. It is also the direct sequel to LlamaIndex's own 「LiteParse: Local Document Parsing for AI Agents」 — that post shipped the *tool*, this one asks whether the agent can be taught to **use** it well, which turns out to be a separate and larger problem. On the cost axis it extends 「The Cost of Overthinking: Why Reasoning Models Fail at Document Parsing」 from model choice to harness guidance.

- **prev** [Equipping agents for the real world with Agent Skills](260301_blog_equipping_agents_agent_skills_anthropic.md) · 260301 — defined the progressive-disclosure skill mechanism
- **next** [Don't Ship Skills Without Evals — Philipp Schmid, Google DeepMind](260714_Blog_Dont_Ship_Skills_Without_Evals.md) · 260714 — formalizes as regression-gated CI what this post does by hand on one skill
- **next** [Building Great Agent Skills: The Missing Manual](260629_Blog_Building_Great_Agent_Skills_The_Missing_Manual.md) · 260629 — no-op-deletion tests = static counterpart to this post's trace-driven rule removal
- **see also** [Code execution with MCP: Building more efficient agents](251104_blog_anthropic_code_execution_with_mcp.md) · 251104

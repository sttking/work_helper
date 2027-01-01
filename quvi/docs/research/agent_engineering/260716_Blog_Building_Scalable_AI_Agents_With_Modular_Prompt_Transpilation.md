# Building scalable AI agents with modular prompt transpilation

**Source** Google Developers · 2026-07-16 · [original](https://developers.googleblog.com/building-scalable-ai-agents-with-modular-prompt-transpilation/) · Simerus Mahesh (Google, Site Reliability Engineer) — Google Developers Blog
**Difficulty** L2 · **Verdict** CORE

## Summary
- A production agent's prompt should stop being a hand-edited string and become a deterministically transpiled build artifact, because prompt maintainability is agent reliability.
- Author it as Jinja2 fragments with includes and macros, then gate the build statically — missing imports, undefined variables, circular imports caught by directed-graph analysis.
- The base prompt then carries only the stable control plane, and an agent that wants to change its own instructions opens a PR rather than mutating them live.


## Progression
This post is a **bridge** that welds two lines in the archive: the Agent-Skills progressive-disclosure cluster and the prompts-as-compiled-artifact line. [「Equipping agents for the real world with Agent Skills」](260301_blog_equipping_agents_agent_skills_anthropic.md) established progressive disclosure as the load-only-what's-needed discipline (SKILL.md + filesystem tool discovery), and [「Building Great Agent Skills: The Missing Manual」](260629_Blog_Building_Great_Agent_Skills_The_Missing_Manual.md) turned that into an authoring craft (how to *write* a good skill). Both treat the skill as an authored document. This post adds the layer neither made explicit: the skill/prompt is a **build target with a compiler in front of it** — a template transpiler with a static dependency graph and a CI drift-gate. The delta against [「DSPy: Compiling Declarative Language Model Calls」](231005_DSPy_Compiling_Declarative_Language_Model_Calls.md) is sharp and worth stating precisely: DSPy also "compiles" prompts, but its compile is an *optimizer* — it searches few-shot demonstrations / instructions against a metric, so the output is *learned* and non-deterministic. This post's "transpile" is the opposite — a **deterministic** include/macro expansion with zero learning, whose value is reproducibility and static verifiability, not accuracy lift. So the two occupy complementary rungs: DSPy optimizes *what the prompt should say*, transpilation guarantees *the emitted prompt is exactly what source says, verifiably, every build*. The prompt-transpilation/build-discipline sub-theme is sparse here even though the Skills cluster is dense, which is why this attaches as a bridge rather than a redundant entry.

- **prev** [Equipping agents for the real world with Agent Skills](260301_blog_equipping_agents_agent_skills_anthropic.md) · 260301 — progressive-disclosure origin (Agent Skills) this build-discipline post extends
- **prev** [Building Great Agent Skills: The Missing Manual](260629_Blog_Building_Great_Agent_Skills_The_Missing_Manual.md) · 260629 — skill-authoring craft; this adds the compiler/build-target layer beneath it
- **rival** [DSPy: Compiling Declarative Language Model Calls](231005_DSPy_Compiling_Declarative_Language_Model_Calls.md) · 231005 — DSPy optimizes prompts (learned) vs deterministic template transpilation

# AI-Native Organisations Run on Skills: How to Structure and Scale Them — Imad Touil, QuantumBlack

**Source** AI Engineer (Imad Touil, QuantumBlack) · 2026-08-28 · [original](https://www.youtube.com/watch?v=M05vON8i0aI) · Imad Touil (Distinguished Engineer, QuantumBlack) — AI Engineer conference talk
**Difficulty** L2 · **Verdict** CORE
- **Source access**: auto-generated captions only; diagrams and the simulation dashboard are narrated rather than legible. ASR corrections: "entropic" → Anthropic, "microser" → microservices, "vip coding" → vibe coding, "composible" → composable, "depths" → debts. The speaker's name is rendered "Imatel" in the captions; the title spelling is used. The skills benchmark he cites is unnamed and unquantified, and the six-month study is a **parameterised simulation**, not a measurement.

## Summary

- Of a workflow's four parts, hooks only fire on events, sub-agents mostly guard the context window, and almost nobody writes MCP servers — so the organisation's know-how ends up in skills.
- Ungoverned skills are a recognisable technical debt: silent duplication, quality decay against new models, no owner, no composability, and a script-carrying supply-chain surface.
- The fix is the microservices-era answer wholesale — catalog, dependencies, versioning, access control — and then named human owners, because governance is where technology stops.

## Progression
This is **AA-SkillLibrary-Ops**'s **governance-platform** entry, and it supplies the requirements list the line has been circling. 「Building signals that trade themselves」 is the only member to reach governance at all, and it does so *through a failure* — adoption succeeded while the library went unmanaged. Touil starts where that ended and specifies what a central platform must hold: a searchable catalog with metadata, an MCP over that catalog plus a CLI to pull, inter-skill dependencies, versioning and lifecycle so a harness fetches the current release, access control, and evaluation and observability. [「Agent Plugins Specification 1.0.0」](260806_Blog_Agent_Plugins_Specification_1_0_0.md) standardises the bundle once a library outgrows one repo; this is the layer above the bundle — the registry and the ownership model around it.

Its framing move is the one worth keeping: **skills are microservices, and this problem was already solved once**. Reusable, modular, discoverable, portable, specialised, composable, consistent, cost-efficient — and the discoverability answer is explicitly Backstage's service catalog, where you find the owner without asking anyone. That lineage claim reframes skills governance from a novel AI problem into a platform-engineering one with a known playbook.

It also carries a practitioner-side security point: skills carry **scripts**, so pulling a public one without a checking pipeline is a supply-chain decision, and auto-evolving skills without governance amplify that risk.

Register caveat: a consultancy talk with no measurement. The skills benchmark is unnamed, the six-month org study is a **simulation with chosen parameters**, and the governance prescription is argued from analogy rather than from outcome data.

- **peer** [Agent Plugins Specification 1.0.0](260806_Blog_Agent_Plugins_Specification_1_0_0.md) · 260806 · [Don't Ship Skills Without Evals — Philipp Schmid, Google DeepMind](260714_Blog_Dont_Ship_Skills_Without_Evals.md) · 260714
- **see also** [Building Great Agent Skills: The Missing Manual](260629_Blog_Building_Great_Agent_Skills_The_Missing_Manual.md) · 260629

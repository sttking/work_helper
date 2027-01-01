# Simon Willison in conversation with Cat Wu & Thariq Shihipar, Anthropic

**Source** Anthropic (AI Engineer World's Fair 2026) · 2026-07-15 · [original](https://www.youtube.com/watch?v=uU5Gv2h8-9g) · Cat Wu (PM, Claude Code) & Thariq Shihipar (Engineer, Claude Code) · Anthropic — interviewed by Simon Willison · AI Engineer World's Fair 2026 (channel: AI Engineer)
**Difficulty** L2 · **Verdict** KEEP

## Summary
- A first-party field report on running a coding-agent harness at Anthropic, timed to the Fable launch: the harness is re-cut every model generation, not tuned incrementally.
- The move that follows is "give context, not constraints" — examples and hard "do nots" now hold a smarter model back, so the system prompt was cut ~80% and each model gets its own.
- Everything else rests on two substrates: a classifier-gated auto mode that makes untrusted input safe to act on, and an eval set trusted enough to make a new model drop-in.

## Progression
Sits on the **AA-Harness** line as the first-party fireside companion to [Field Guide to Fable (260706)](260706_Blog_Field_Guide_To_Fable.md) — same team, same core thesis ("the harness is a function of our understanding of Claude, re-cut every generation; the ~80% system-prompt cut because examples now *constrain* a smarter model") — but broadens it into auto-mode security, tool design, code-review automation, and Claude Tag multiplayer. It deepens the Claude Code cluster and updates first-party the two security pieces it extends — 「Claude Code auto mode (260325)」 (here we get the Sonnet-classifier + dynamic-permissions + sandbox-network-gating mechanics) and 「Claude Code Sandboxing (251020)」 — as well as the reverse-engineered internals of [the Claude Code source-leak analysis (260401)](260401_blog_latent_space_claude_code_source_leak.md) (tool cardinality, system prompt). Its eval-driven-drop-in thread and the "the constraint is the *skill* of building good evals, not the tooling" audience answer connect to [Don't Ship Skills Without Evals (260714)](260714_Blog_Dont_Ship_Skills_Without_Evals.md).

- **peer** [Field Guide to Fable](260706_Blog_Field_Guide_To_Fable.md) · 260706 · [[AINews] The Claude Code Source Leak](260401_blog_latent_space_claude_code_source_leak.md) · 260401 · [Anthropic Engineer on the Future of Coding with AI | Thariq Shihipar](260716_Blog_Anthropic_Engineer_On_The_Future_Of_Coding_With_AI_Thariq_Shihipar.md) · 260716
- **see also** [Don't Ship Skills Without Evals — Philipp Schmid, Google DeepMind](260714_Blog_Dont_Ship_Skills_Without_Evals.md) · 260714

# [AINews] The Claude Code Source Leak

**Source** Latent Space · 2026-04-01 · [original](https://www.latent.space/p/ainews-the-claude-code-source-leak) · swyx (Latent Space)
**Difficulty** L2 · **Verdict** CORE
- **Source access**: paid Substack — the leak analysis and Twitter recap render in full; it truncates at the "Facts vs. opinions" section behind a 7-day-trial gate.

## Summary
- Claude Code's source leaked through shipped source maps — 500k+ lines — and what it exposed was orchestration logic, not model weights: a first public look inside a mature commercial harness.
- The sharpest finding is that subagents fork the parent's KV cache, so they inherit full context without re-priming — parallelism is basically free.
- The rest is context discipline: memory as a MEMORY.md index over on-demand topic files, an `autoDream` pass that removes contradictions, and under 20 of 60+ tools default-on.

## Progression
Connects directly to existing documents covering Claude Code's architecture. [How Claude Code Works (251226)](251226_how_claude_code_works.md) analyzed the architecture based on public information — the while-loop agent, bash-centric tool use, CLAUDE.md, context compaction, etc. 「Claude Code Best Practices (250701)」 laid out the official best practices, and 「Beyond permission prompts: making Claude Code more secure and autonomous (251020)」 disclosed the sandboxing architecture. This post offers a chance to confirm **the actual shape of Claude Code's internal implementation, which had until now relied on conjecture, through the source-code leak**, revealing concrete patterns of system-prompt engineering and tool design.

- **prev** [How Claude Code Works](251226_how_claude_code_works.md) · 251226
- **peer** [Simon Willison in conversation with Cat Wu & Thariq Shihipar, Anthropic](260715_Blog_Simon_Willison_In_Conversation_With_Cat_Wu_Thariq_Shihipar_Anthropic.md) · 260715
- **see also** [Field Guide to Fable](260706_Blog_Field_Guide_To_Fable.md) · 260706

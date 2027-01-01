# How Claude Code Works

**Source** AI Engineer · 2025-12-26 · [original](https://www.youtube.com/watch?v=RFKCzGlAU6Q) · AI Engineer, Jared Zoneraich (PromptLayer)
**Difficulty** L3 · **Verdict** CORE

## Summary
- An independent reverse-engineering of Claude Code, not endorsed by Anthropic, argues the innovation is "give it tools and get out of the way": a while loop, tool calls, a better model.
- What the previous two years added is gone — RAG, embeddings, classifiers, DAGs — replaced by Bash as universal adapter, CLAUDE.md as markdown constitution, and a prompt-only to-do list.
- Comparing Codex, Cursor Composer and AMP, he claims there is no global maximum for agent design, so taste and architecture decide, and evaluation should start from back tests.

## Progression
Whereas 「Claude Code Best Practices」 presented optimal usage from the user's perspective, this post dissects Claude Code's internal architecture (while loop, tool design, context management, sub-agents) from a reverse-engineering perspective, and adds a design-philosophy comparison with other coding agents (Codex, Cursor, AMP).

- **next** [[AINews] The Claude Code Source Leak](260401_blog_latent_space_claude_code_source_leak.md) · 260401

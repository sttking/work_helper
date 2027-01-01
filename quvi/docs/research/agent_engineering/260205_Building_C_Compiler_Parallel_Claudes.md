# Building a C Compiler with a Team of Parallel Claudes

**Source** Anthropic · 2026-02-05 · [original](https://www.anthropic.com/engineering/building-c-compiler) · Nicholas Carlini (Anthropic)
**Difficulty** L3 · **Verdict** CORE

## Summary
- Anthropic researcher Nicholas Carlini built a Rust-based C compiler from scratch as an experiment, running 16 Claude instances in parallel.
- Two weeks and roughly 2,000 Claude Code sessions, 2 billion input tokens and 140 million output tokens produced a 100,000-line compiler.
- It compiles the Linux 6.9 kernel to boot on x86/ARM/RISC-V and builds QEMU, FFmpeg, SQLite, PostgreSQL and Redis, yielding lessons on agent coordination, test strategy and autonomous loop design.

## Progression
- **prev** [Effective Harnesses for Long-Running Agents](251126_Effective_Harnesses_For_Long_Running_Agents.md) · 251126
- **prev** [Read vs Write: The Multi-Agent Split Debate (4-post arc, 2025-06)](250616_blog_read_vs_write_multi_agent_split_debate.md) · 250616

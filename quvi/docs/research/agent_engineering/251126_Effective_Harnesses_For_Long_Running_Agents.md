# Effective harnesses for long-running agents

**Source** Anthropic · 2025-11-26 · [original](https://www.anthropic.com/engineering/effective-harnesses-for-long-running-agents) · Justin Young (Anthropic)
**Difficulty** L2 · **Verdict** STAR
- **Model used in the case study**: Claude Opus 4.5 (building a claude.ai clone)

## Summary
- Long-running agents stall across sessions because the context window ends before the work does.
- Anthropic's answer is a two-agent split: an initializer writes 200+ features as failing JSON entries, and a coding agent works on only one feature at a time.
- Git commits and a progress file carry state across windows; a feature counts as done only after end-to-end browser verification.

## Progression
Where [«Harness Engineering»](250801_Harness_Engineering.md) defined the harness concept and «Doubling Down on DeepAgents» extended a general-purpose framework with pluggable backends, Anthropic now presents a multi-session harness pattern along the new dimension of long-running execution.

- **prev** [Building Effective Agents](241219_Building_Effective_Agents.md) · 241219
- **prev** [The Think Tool](250320_The_Think_Tool.md) · 250320 — AA-4/AA-1: mid-task self-check developed into the long-running harness pattern
- **prev** [Harness Engineering](250801_Harness_Engineering.md) · 250801
- **prev** [Read vs Write: The Multi-Agent Split Debate (4-post arc, 2025-06)](250616_blog_read_vs_write_multi_agent_split_debate.md) · 250616 — carried from 250613
- **next** [Recursive Language Models](../context_memory/260101_Recursive_Language_Models.md) · 260101
- **next** [Scaling Managed Agents: Decoupling the brain from the hands](260204_blog_scaling_managed_agents_anthropic.md) · 260204
- **next** [Building a C Compiler with Parallel Claudes](260205_Building_C_Compiler_Parallel_Claudes.md) · 260205
- **next** [Equipping agents for the real world with Agent Skills](260301_blog_equipping_agents_agent_skills_anthropic.md) · 260301
- **next** [Harness design for long-running application development](260324_blog_harness_design_long_running_apps_anthropic.md) · 260324
- **next** [Continually improving our agent harness](260430_blog_cursor_continually_improving_agent_harness.md) · 260430
- **next** [Claude for Long-Horizon Tasks — Lance Martin, Anthropic](260722_Blog_Claude_For_Long_Horizon_Tasks_Lance_Martin_Anthropic.md) · 260722

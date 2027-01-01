# Do Context Files Help Coding Agents? A Two-Agent Ablation Study on Real Repositories

**Source** arXiv preprint · 2026-07-28 · [original](https://arxiv.org/abs/2607.27250) · Prakhar Khatri
**Difficulty** L3 · **Verdict** KEEP

## Abstract

Persistent context files (`AGENTS.md`, `CLAUDE.md`) are standard practice for steering coding agents, and the published evidence for their effectiveness is contradictory. This paper runs a controlled ablation of context-injection strategy across **two frontier agents** (Claude Code and Codex), **17 real tasks from 3 repositories** (15 shared + 2 Codex-only), and **288 evaluated runs** with gold-test evaluation. Context strategy does not measurably move correctness on either agent — bounded to **≤10–15 pp via equivalence testing**. A failure-mode triage explains why: agents fail on **implementation skill** (feature design, pattern selection, exact wiring), not on missing repository knowledge that a context file could supply, and a manipulation probe confirms the real `AGENTS.md` never converts a near-miss into a pass on either agent. The paper further shows that **borderline task difficulty is agent-specific** (Spearman ρ = 0.75), which is offered as a candidate explanation for the field's contradictory results: single-agent studies draw their tasks from *different agents' informative bands*. All code, data, and analysis are released.

## Progression
- **next** [Have dbt skills been bitter lesson'd?](../agent_engineering/261030_Blog_Have_Dbt_Skills_Been_Bitter_Lessond.md) · 261030 — same null result moved from AGENTS.md to skills, with the same diagnosis: agents fail on process and implementation, not on knowledge a file could supply
- **peer** [Instruction Adherence in Coding Agent Configuration Files: A Factorial Study of Four File-Structure Variables](../agent_engineering/260511_Instruction_Adherence_Coding_Agent_Configuration_Factorial_Study.md) · 260511

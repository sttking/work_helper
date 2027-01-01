# How Agent Skills Fail under Long Contexts: A White-Box Study in Code Auditing

**Source** arXiv preprint · 2026-07-20 · [original](https://arxiv.org/abs/2607.17937) · Yue Xue
**Difficulty** L2 · **Verdict** CORE

## Abstract
Agent Skills package procedural instructions and checks for general-purpose agents, but **loading a skill does not guarantee that every requirement remains active throughout a long tool-using trajectory**. The paper studies this in a **production-derived, white-box code-audit workflow**. Holding the task and **24 artifact checks** fixed, it varies the surrounding context and classifies where failures first become visible: **lost requirements, editing drift, failed checking, or non-agent evaluator/runtime failures**. Codex with gpt-5.4-mini passes **8/10 runs in a 10,991-character clean context** but only **3/10** in both a **299,140-character relevant** context and an **equal-length irrelevant** context. This 50-percentage-point difference is large but **remains trend-level under two-sided Fisher tests (p = 0.0698)**. Requirement coverage nevertheless **stays above 92%** in both long conditions — showing that **a few omissions can invalidate an otherwise complete artifact**. A second task passes all clean and long runs, so **the evidence does not support a universal context-length threshold**. A detailed **external checklist passes 10/10 runs, compared with 5/10 for a generic self-check (p = 0.0325)**. Coding-agent scaffolds may help by selecting a smaller working set, but they do not eliminate failures.

## Progression
- **empirical_backup** [ContextCov: Deriving and Enforcing Executable Constraints from Agent Instruction Files](260228_ContextCov_Executable_Constraints.md) · 260228 · [How Stripe Built their Knowledge AI Platform: A Company-Wide AI Agent on Deep Agents, Live in 1 Week](260803_Blog_How_Stripe_Built_Their_Knowledge_AI_Platform_Company_Wide_AI_Agent_On_Deep_Agents.md) · 260803
- **peer** [Instruction Adherence in Coding Agent Configuration Files: A Factorial Study of Four File-Structure Variables](260511_Instruction_Adherence_Coding_Agent_Configuration_Factorial_Study.md) · 260511

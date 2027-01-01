# Instruction Adherence in Coding Agent Configuration Files: A Factorial Study of Four File-Structure Variables

**Source** arXiv preprint · 2026-05-11 · [original](https://arxiv.org/abs/2605.10039) · Damon McMillan
**Difficulty** L3 · **Verdict** CORE

## Abstract
A factorial study of how structural decisions in coding agent configuration files (CLAUDE.md, AGENTS.md, Cursor Rules) affect instruction adherence. Scale: **1,650 Claude Code CLI sessions yielding 16,050 function-level observations**, across two TypeScript codebases, **three frontier models** and **five coding tasks**, manipulating four variables — file size (**25 to 500 lines**), instruction position, file architecture, conflicting-instruction presence. Compliance is measured against "**a trivial target annotation**". Analysis is mixed-effects GLMM **with a Bayesian companion**.

"None of the four structural variables **or three two-way interactions** in the design produces a detectable contrast after multiple-testing correction."

🔑 **But the four nulls are not equivalent, and this is the paper's own distinction**: "the **size and conflict** nulls are supported by **affirmative-null Bayes factors (BF10 between 0.05 and 0.10)**; the **position and architecture** nulls are **failures to reject without Bayes-factor support**." Two are evidence of absence; two are absence of evidence.

The largest measured effect is within-session: each additional function generated is associated with **~5.6% lower odds of compliance per generation step (OR = 0.944)** within the tested session-length range, "though the relationship is **non-monotonic** rather than a constant per-step effect." It is detectable on **two of the three** multi-function tasks and reproduces in direction on the second codebase and on Opus 4.6. ⚠️ **The authors flag it as post-hoc**: "this finding was identified during analysis rather than pre-specified."

The stated conclusion is about *what does* vary: "compliance varies systematically **between coding tasks** and across each session's sequence of generated functions, with the shape of the within-session trend depending on the task."

## Progression
- **peer** [How Agent Skills Fail under Long Contexts: A White-Box Study in Code Auditing](260720_Paper_How_Agent_Skills_Fail_Under_Long_Contexts_White_Box_Study_In_Code_Auditing.md) · 260720 · [Do Context Files Help Coding Agents? A Two-Agent Ablation Study on Real Repositories](../agent_evaluation/260728_Paper_Do_Context_Files_Help_Coding_Agents_A_Two_Agent_Ablation_Study_On_Real_Repositories.md) · 260728

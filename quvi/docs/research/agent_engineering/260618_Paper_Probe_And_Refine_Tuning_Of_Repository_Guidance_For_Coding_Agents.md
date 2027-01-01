# Probe-and-Refine Tuning of Repository Guidance for Coding Agents

**Source** arXiv preprint · 2026-06-18 · [original](https://arxiv.org/abs/2606.20512) · Asa Shepard, Jeannie Albrecht (affiliation not listed)
**Difficulty** L3 · **Verdict** CORE

## Abstract
LLM coding agents should be able to make better use of repository guidance files (AGENTS.md-style repository instructions). This paper proposes **probe-and-refine tuning** — a method that *iteratively diagnoses and patches* a guidance file using synthetic bug-fix probes. Each probe exposes weaknesses in the guidance via a single-shot LLM call, and that diagnosis is used to fix the guidance. Evaluated on SWE-bench Verified with Qwen3.5-35B-A3B, probe-and-refine guidance reached a **mean resolve rate of 33.0%**, statistically significantly (p < 0.001) outperforming the static knowledge base baseline (28.3%) and the unguided baseline (25.5%). Notably, the improved guidance produced an evaluable patch on 14.5%p more instances, yet per-patch precision was statistically flat (~59%, p = 0.119) — i.e., the guidance does not raise patch *quality* but makes the agent **reach the right file**. The gain is budget-gated (probe-refined actually *trails* static guidance at a 50-step budget) and, critically, **does not transfer across models**: guidance tuned on Qwen collapses to 13.2% when applied to Nemotron-3-Nano-30B-A3B.

## Progression
- **peer** [ContextCov: Deriving and Enforcing Executable Constraints from Agent Instruction Files](260228_ContextCov_Executable_Constraints.md) · 260228
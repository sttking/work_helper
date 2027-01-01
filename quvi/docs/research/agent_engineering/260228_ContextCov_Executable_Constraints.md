# ContextCov: Deriving and Enforcing Executable Constraints from Agent Instruction Files

**Source** arXiv · 2026-02-28 · [original](https://arxiv.org/abs/2603.00822) · Reshabh K Sharma
**Difficulty** L2 · **Verdict** CORE

## Abstract
To address the phenomenon (Context Drift) where LLM agents deviate from project-specific guidelines such as AGENTS.md, this paper proposes ContextCov, a framework that converts natural-language instructions into executable guardrails. **The configuration ecosystem had been surveyed for adoption, but a mechanism that actively enforces natural-language instructions against deviation at execution time was absent.** ContextCov extracts natural-language constraints and synthesizes enforcement checks across three domains: static AST analysis, runtime command interception, and architecture validation. It extracted more than 46,000 executable checks from 723 open-source repositories and achieved 99.997% syntax validity, providing an automated compliance layer for agent-driven development.

⚠️ **The 99.997% covers three quarters of the checks, not all of them.** Of the 46,316 synthesized checks, only **34,374 require syntax validation** — Source, Process, and *deterministic* Architectural. The remaining **11,942 semantic Architectural checks (26%) are excluded because they "use natural language prompts rather than executable code."** Within the validated subset, 34,373 of 34,374 passed, i.e. exactly one syntax failure. So "46,000+ executable checks at 99.997% validity" conflates two different denominators, and a quarter of the output is not executable code at all.

**And the paper's substantive empirical result is not the validity rate.** RQ2 runs the checks against the repositories and finds **over 500,000 violations across 723 repos, with 81% of repositories containing at least one** — evidence that Context Drift between documented instructions and actual code is already widespread, independent of agents.

## Progression
- **peer** [Probe-and-Refine Tuning of Repository Guidance for Coding Agents](260618_Paper_Probe_And_Refine_Tuning_Of_Repository_Guidance_For_Coding_Agents.md) · 260618

# Natural-Language Agent Harnesses

**Source** arXiv · 2026-03-26 · [original](https://arxiv.org/abs/2603.25723) · Linyue Pan, Shuo Guo, Jingchen Ni, Hai-Tao Zheng (Shenzhen International Graduate School, **Tsinghua University**); Lexiao Zou (**Harbin Institute of Technology, Shenzhen**). Zheng is corresponding.
**Difficulty** L3 · **Verdict** CORE

## Abstract

Agent performance increasingly depends on harness engineering, but harness design is usually buried in controller code and runtime-specific conventions, making it hard to treat as an object of transfer, comparison, and scientific study.
**An approach that academically systematizes — via natural-language portable artifacts (NLAH) and formal contracts — the practical flow that evolved in the AA-1 blog progression from the harness concept (250801) → Codex application → pluggable → long-running → benchmark validation.**
This paper asks whether an agent harness's high-level control logic can be externalized into portable, executable artifacts. It introduces Natural-Language Agent Harnesses (NLAHs), which express harness behavior in editable natural language, and proposes the Intelligent Harness Runtime (IHR), a shared runtime that interprets those documents into agent calls, handoffs, state updates, validation gates, and artifact contracts. It conducts controlled evaluations across **three** benchmark families — coding (SWE-bench Verified), **terminal-use (Terminal-Bench 2.0)**, and computer-use (OSWorld).

**The result that actually carries the paper is representational, not performance-related.** The measured task outcomes are a *tie at best* — and on all three benchmarks the paper's own runtime is **beaten by simply pasting the same NLAH text in as an ordinary prompt**. What NLAH+IHR wins on is conciseness of the inspectable policy: the readable harness for Live-SWE shrinks from **60.1k tokens across 68 files to 2.9k tokens in 3 files**. The paper is honest about this ordering — "the conciseness audit … shows the strongest representation-level result" — and the framing to carry forward is that this is a **representation** contribution with performance parity as a feasibility precondition, not a performance contribution.

**The conceptual frame (Fig. 1)** is a spectrum of *how much external control* is imposed on a run: restrictive **code harness** (hard control via program logic) → **NLAH+IHR** (policy in readable text, executed by a shared runtime through child-agent calls) → no external harness at all, i.e. **self-harnessing**, named as a possible future design where a controller model directly harnesses other models. The paper's design point is deliberately the middle.

**The division of labour is stated as a guard against overclaim**: natural language carries *policy* (task decomposition, role contracts, evidence discipline, retry logic, state handoff, validation strategy); code keeps *mechanism* (tests, parsers, sandboxing, benchmark adapters, artifact validators) "because they require exact and reproducible behavior."

## Progression
- **next** [Architectural Design Decisions in AI Agent Harnesses](260420_Architectural_Design_Decisions_AI_Agent_Harnesses.md) · 260420
- **rival** [LLM-as-Code Agentic Programming for Agent Harness](260614_Paper_LLM_As_Code_Agentic_Programming_For_Agent_Harness.md) · 260614 — Describing the harness in natural language vs program code; flexibility vs determinism

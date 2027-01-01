# Prime Agent: A Self-Improving RLM Harness

**Source** arXiv preprint · 2026-08-24 · [original](https://arxiv.org/abs/2608.23552) · Seth Karten, Alex L. Zhang, Kevin Thomas, Sebastian Müller, Elie Bakouch, Daniel Auras, Mika Senghaas, Fares Obeid, Konstantin Dunas, Johannes Hagemann, Sami Jaghouar (Prime Intellect — inferred from the code release; affiliations not listed on the arXiv abstract page)
**Difficulty** L3 · **Verdict** CORE
- **Source access**: arXiv abstract page only (no PDF read). The abstract carries the architecture, the ARC-AGI-3 headline, the domain list and the Factorio finding. Per-domain tables, baseline harness names and the ten figures are not visible. Code: https://github.com/PrimeIntellect-ai/prime-agent

## Abstract

Language models are **sequential processors**, but long-horizon agency requires **external information and computation beyond model weights and active context**. **Prime Agent** is an open-source harness for long-horizon evaluation and coding-agent workflows. A **persistent IPython REPL** follows the **Recursive Language Model (RLM)** abstraction for programmatic context processing and test-time compute, while **Continual Harness** preserves **histories, memories, skills, prompts and subagent specifications across trajectories**. **Recursive subagents** coordinate through direct agent-to-agent communication, and the **Agents View** lets humans inspect and manage daemon-backed sessions. Prime Agent standardizes **execution, recovery, verification and resource accounting** while leaving **strategy construction to the model** — a "low-friction, expressive membrane" that **prevents harness failures from becoming model failures** and pushes measurement toward the model's true maximal capability. It raises **ARC-AGI-3 RHAE Best@1 from 30% to 95.5%** and matches or exceeds native and popular harnesses across long-context coding, GPU-kernel generation, emulator construction and autonomous nanoGPT speedruns. On **Factorio**, refinement allows continuous technology progression and dedicated subagents enable parallelized work.

## Progression
- **prev** [Self-Improving Agents: the Agent Harness for Reliable Code](260217_Closing_The_Loop_Agents_Telemetry.md) · 260217 — telemetry closes the loop around a deployed agent; here the loop is inside the harness persistence layer

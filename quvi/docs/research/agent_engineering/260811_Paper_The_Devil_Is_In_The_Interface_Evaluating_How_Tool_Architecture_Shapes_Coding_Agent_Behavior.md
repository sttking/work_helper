# The Devil Is in the Interface: Evaluating How Tool Architecture Shapes Coding Agent Behavior

**Source** arXiv preprint · 2026-08-11 · [original](https://arxiv.org/abs/2608.11386) · Xiangzhe Xu, Hamidreza Saghir, Qianhui Wu, Marc-Alexandre Côté, Tong Wang, Kiran Lakkaraju, Kexin Pei, Xiangyu Zhang (affiliations not listed on the arXiv abstract page)
**Difficulty** L3 · **Verdict** CORE
- **Source access**: arXiv abstract page only (no PDF read). The identity of the six tool architectures, the benchmark(s) and backbone model(s) behind the 11,700 trajectories, the definition used for "consistency," and the statistical treatment are **unverified** — the numbers below are the headline figures as stated on the abstract page.

## Abstract

The paper asks how **tool architecture** — the shape of the interface an agent is given, not the model behind it — changes coding-agent behavior. It runs **controlled experiments over six tool architectures** on **repository-level issue fixing**, evaluating **11,700 trajectories**. Four findings are reported: (1) more **structured, low-level interfaces improve consistency across repeated attempts by up to 4.7×**; (2) **natural-language search** expands file discovery by **more than 11%**; (3) **Python CodeAct-style interfaces** reach comparable task outcomes with **41.6% fewer steps and 56.3% lower token usage**; and (4) **text-based reasoning tools** (think/scratchpad-style tools that do not touch the environment) show **limited behavioral impact**. The organizing move is that the dependent variable is **dispersion across repeated attempts**, not mean pass rate — the interface is evaluated on how *repeatable* it makes the agent, and only secondarily on how *good*.

## Progression
- **prev** [Instruction Adherence in Coding Agent Configuration Files: A Factorial Study of Four File-Structure Variables](260511_Instruction_Adherence_Coding_Agent_Configuration_Factorial_Study.md) · 260511
- **prev** [Output Format x Model Identity: Interaction Effects in Single-Round Coding Agent Performance](../agent_evaluation/260723_Paper_Output_Format_X_Model_Identity_Interaction_Effects_In_Single_Round_Coding_Agent_Performance.md) · 260723
- **rival** [The Scaffolding Matters More Than the Interface: A Controlled Comparison of MCP and CLI Tool Use Across Seven Agent Scaffoldings, Five Language Models, and One Software Task](260809_Paper_The_Scaffolding_Matters_More_Than_The_Interface_MCP_Vs_CLI_Across_Seven_Agent_Scaffoldings.md) · 260809 — inverts the scaffold-dominates conclusion by moving the measured quantity from mean accuracy/cost to run-to-run dispersion
- **peer** [Architectural Design Decisions in AI Agent Harnesses](260420_Architectural_Design_Decisions_AI_Agent_Harnesses.md) · 260420

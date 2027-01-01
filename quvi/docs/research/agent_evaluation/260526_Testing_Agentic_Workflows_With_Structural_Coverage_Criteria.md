# Testing Agentic Workflows with Structural Coverage Criteria

**Source** arXiv preprint · 2026-05-26 · [original](https://arxiv.org/abs/2605.26521) · Nafiseh Kahani (Dept. of Systems and Computer Engineering, **Carleton University**, Ottawa), Mojtaba Bagherzadeh (**Cisco Systems**, Ottawa)
**Difficulty** L3 · **Verdict** CORE

## Abstract
Multi-agent systems increasingly expose explicit workflow structure — agents, tools, tool-access rules, restrictions, delegation paths, etc.
**Where [Automated Benchmark Auditing (260525)](260525_Automated_Benchmark_Auditing_For_AI_Agents_And_Large_Language_Models.md) audited the hidden defects of benchmark *tasks*, this paper shifts the object of evaluation to the multi-agent *workflow structure* — representing the workflow as a typed coordination graph and deriving allowed-tool, delegation, and restricted-tool coverage obligations — proposing a structural testing adequacy layer.**
Existing evaluation methods do not systematically handle this structure, and this paper proposes a **structural testing** approach to multi-agent workflow specifications. It represents the workflow as a typed coordination graph and derives coverage obligations over **four** criteria — reachable agents (C1), allowed tool edges (C2), restricted tool edges (C3), delegation edges (C4). It combines coverage-driven generation with DSPy-based scenario realization to generate executable tests, implemented as a prototype for **OpenAI Agents SDK-style** workflows and evaluated on **ten SDK-derived workflows comprising 49 reachable agents, 47 tools, and 403 structural obligations**. Generated scenarios witness **45/65 (69.2%) allowed-tool** and **31/41 (75.6%) delegation** obligations within a bounded refinement budget, and the adversarial restricted-tool criterion elicits **23/248 (9.3%) restricted-call violations** — separating workflows whose restrictions hold under probing from workflows with concrete misrouting failures. The paper's own framing: structural coverage "does not replace semantic or end-to-end evaluation, but reveals whether declared agents, tool-access rules, restrictions, and delegation paths have been exercised."

⚠️ *Internal inconsistency in the paper itself.* The Abstract and Introduction both state "**54/75** allowed-tool obligations and **36/48** delegation obligations," but Table I (Al=65, De=41), Table II, and every RQ2 statement report **45/65 and 31/41**. The body figures are the ones that reconcile with the stated total — 49 + 65 + 248 + 41 = 403 exactly, whereas the abstract's denominators would give 420 — so this document cites the body numbers throughout.

## Progression
- **prev** [Automated Benchmark Auditing for AI Agents and Large Language Models](260525_Automated_Benchmark_Auditing_For_AI_Agents_And_Large_Language_Models.md) · 260525
- **see also** [Agent Evaluation Readiness Checklist](260327_blog_agent_evaluation_readiness_checklist_langchain.md) · 260327

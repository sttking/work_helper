# Better tools made Copilot code review worse. Here's how we actually improved it.

**Source** GitHub · 2026-07-10 · [original](https://github.blog/ai-and-ml/github-copilot/better-tools-made-copilot-code-review-worse-heres-how-we-actually-improved-it/) · Napalys Klicius (@Napalys, Software Engineer building agentic systems — GitHub)
**Difficulty** L3 · **Verdict** KEEP

## Summary
- GitHub replaced Copilot code review's bespoke file tools with the better-maintained shared `grep`/`glob`/`view` harness, and review quality got worse.
- The agent fell into a browsing loop of broad exploration and path guessing, because the shared tools carried generic coding-assistant guidance rather than review guidance.
- Rewriting the instructions into a diff-anchored narrow-then-read workflow cut roughly 20% of average review cost; the tools were never the problem.

## Progression
This post is the concrete production case study for a design line the collection has been building. 「Harness Engineering: Humans Steer, Agents Execute (AI Engineer Keynote)」 framed the harness (prompts, tools, context) as the engineer's primary lever and named code-review automation as a target; 「Building Agent Interfaces: Lessons from Chrome DevTools (MCP) for Agents」 established that "the schema is the agent's UI," that tool descriptions are API documentation, and that *more* tools (the 25-tool split) merely shifts the burden; and [「Improving Agents is a Data Mining Problem」](260707_Blog_Improving_Agents_Is_A_Data_Mining_Problem.md) argued that harness engineering — driven by traces and benchmarks — is the high-bandwidth surface to exhaust first. This post supplies the empirical punchline those pieces implied: swapping in objectively "better" shared tools *degraded* an agentic product until the instructions were re-anchored to the task, proving that tool capability is subordinate to instruction–workflow alignment.

- **prev** [Improving Agents is a Data Mining Problem](260707_Blog_Improving_Agents_Is_A_Data_Mining_Problem.md) · 260707 — harness-first funnel driven by traces/benchmarks; this supplies the empirical regression case
- **prev** [Why Grep Beat Embeddings in Our SWE-Bench Agent](../context_memory/250911_Why_Grep_Beat_Embeddings.md) · 250911 — Related-Posts tool-design lesson
- **next** [Deep Agents v0.7](260729_Blog_Deep_Agents_v0_7.md) · 260729 — empirical antecedent on the harness-tuning line: instruction-workflow alignment dominates tool capability; v0.7 deletes the prose that duplicates the schema
- **empirical_backup** [Less Context, Better Agents: Efficient Context Engineering for Long-Horizon Tool-Using LLM Agents](../context_memory/260608_Paper_Less_Context_Better_Agents_Efficient_Context_Engineering_Long_Horizon_Tool_Using_LLM_Agents.md) · 260608
- **peer** [The Scaffolding Matters More Than the Interface: A Controlled Comparison of MCP and CLI Tool Use Across Seven Agent Scaffoldings, Five Language Models, and One Software Task](260809_Paper_The_Scaffolding_Matters_More_Than_The_Interface_MCP_Vs_CLI_Across_Seven_Agent_Scaffoldings.md) · 260809
- **see also** [Building uReview, Uber's Multi-Agent Code Review Engine — Will Bond & Ameya Ketkar, Uber](../agent_evaluation/260828_Blog_Building_uReview_Ubers_Multi_Agent_Code_Review_Engine.md) · 260828
- **theoretical_motivation** [OpenCodeReview: Determinism over Non-Determinism for Cost-Effective Agent-Based Code Review](260810_Paper_OpenCodeReview_Determinism_Over_Non_Determinism_For_Cost_Effective_Agent_Based_Code_Review.md) · 260810

# How we made GitHub Copilot CLI more selective about delegation

**Source** GitHub · 2026-06-12 · [original](https://github.blog/ai-and-ml/how-we-made-github-copilot-cli-more-selective-about-delegation/) · Pingping Lin (Principal applied scientist), Yu Hu (Principal applied science manager) — Microsoft Code | AI / GitHub
**Difficulty** L3 · **Verdict** CORE

## Summary

- GitHub Copilot CLI's main agent handed work to subagents too often, and every handoff added coordination overhead, extra tool calls and wait time.
- A "narrowest effective path" policy keeps simple discovery and edits on the main agent and delegates only broad, cross-cutting or parallelizable work.
- A production A/B gave tool failures -23%, P95 user wait -5% and P95 per-user subagent LLM duration -18% with no quality regression — from work avoided, not faster calls.

## Progression
The pessimistic lineage of multi-agent design accumulated along two strands. On the academic side, "[In-Context Prompting Obsoletes Agent Orchestration for Procedural Tasks (260430)](260430_In_Context_Prompting_Obsoletes_Agent_Orchestration_Procedural_Tasks.md)" argued that on procedural tasks orchestration is beaten by a single agent + good in-context prompts, and on the industry side "「Multi-Agent Workflows Often Fail (260224)」" (the same GitHub Blog) catalogued, from an engineering perspective, the failure modes in which multi-agent workflows commonly break. This piece backs that "delegate less" thesis with cross-type support by **measuring it via A/B in an actually-deployed product** — where the academic theses were prose·benchmark, here it is production telemetry. Also, where, within the same GitHub Copilot CLI product cluster, "「From one-off prompts to workflows: How to use custom agents in GitHub Copilot CLI (260609)」" (custom agent definition·tool scoping) dealt with *what to delegate and which tools to give*, this piece is one level up — a sequel that measures, in the same product, the decision policy of *when to delegate / not to*.

- **prev** [In-Context Prompting Obsoletes Agent Orchestration for Procedural Tasks](260430_In_Context_Prompting_Obsoletes_Agent_Orchestration_Procedural_Tasks.md) · 260430 — An academic delegate-less thesis — this piece is the production A/B that backs it

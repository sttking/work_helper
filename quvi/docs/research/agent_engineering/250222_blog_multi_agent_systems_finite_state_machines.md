# Building Multi-Agent Systems with Finite State Machines

**Source** AI Engineer · 2025-02-22 · [original](https://www.youtube.com/watch?v=OD13PiXw60o) · AI Engineer (Adam Terlson)
**Difficulty** L3 · **Verdict** CORE

## Summary
- Finite state machines and the Actor model supply exactly what LLMs lack — predictability, traceability, auditability, recoverability, declarative structure — so the pairing is the architecture.
- Five agentic patterns (tool use → feedback → collaboration → orchestration → chartering) all model cleanly as state charts, a ladder you climb only as far as autonomy is actually needed.
- Chartering is the top rung and the novel claim: the LLM writes the state chart itself, splitting planning from execution so an agent can invent a process rather than follow one.

## Progression
Right after [Building Effective Agents (241219)](241219_Building_Effective_Agents.md) defined five workflow patterns (prompt chaining, routing, parallelization, orchestrator-workers, evaluator-optimizer), this talk **reframes the same agentic patterns through the 70-year-old FSM/state-chart formalism**. Its differentiator is introducing proven distributed-systems techniques — hierarchical/parallel states of state charts, guard conditions, event-sourcing-based recovery — into agent design. It then leads into a flow where Temporal-based durable execution handles the same recoverability and durability themes with a different technology stack: 「From Stateless Nightmares to Durable Agents」 converts *tool calls* (not just LLM calls) into replayable activities recorded to an event log for ~5ms crash-resume, and 「OpenAI + Temporal: Building Durable, Production Ready Agents」 wraps the OpenAI Agents SDK Runner in a Workflow so a force-killed run resumes at the exact interruption point without re-spending tokens.

- **prev** [Building Effective Agents](241219_Building_Effective_Agents.md) · 241219
- **next** [Multi-Agents: What's Actually Working](260422_blog_cognition_multi_agents_whats_actually_working.md) · 260422
- **next** [Build durable agents with Temporal and Lakebase](260908_Blog_Build_Durable_Agents_With_Temporal_And_Lakebase.md) · 260908 — event-replay recovery of the FSM formalism, realized as Temporal Event History replay with idempotent Activity retries

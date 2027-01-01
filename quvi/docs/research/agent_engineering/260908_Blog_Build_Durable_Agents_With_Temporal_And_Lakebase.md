# Build durable agents with Temporal and Lakebase

**Source** Databricks · 2026-09-08 · [original](https://www.databricks.com/blog/build-durable-agents-temporal-and-lakebase) · Sam Ingbar
**Difficulty** L2 · **Verdict** KEEP

## Summary
- A long-running agent needs control-flow history, not just a transcript: Temporal's Event History replays recorded tool and model results so a replacement worker resumes after a crash.
- Lakebase holds the application view; deterministic IDs and guarded upserts make at-least-once Activity retries converge on one row, and a zero-row write must be checked, not ignored.
- In the loan-underwriting reference the model only recommends; reviewer Signals are checked against a per-turn review_id to reject stale commands, and policy arrives via a synced table.

## Progression
- **prev** [Building Multi-Agent Systems with Finite State Machines](250222_blog_multi_agent_systems_finite_state_machines.md) · 250222 — event-replay recovery of the FSM formalism, realized as Temporal Event History replay with idempotent Activity retries
- **prev** [Scaling Managed Agents: Decoupling the brain from the hands](260204_blog_scaling_managed_agents_anthropic.md) · 260204 — both externalize run state so a replacement worker resumes after a crash; this splits the replay history from a queryable application projection
- **next** [Tell Only What You Know: An Empirical Study of How Coding-Agent Harnesses Report Interrupted Tool Calls](261229_Paper_Tell_Only_What_You_Know_How_Coding_Agent_Harnesses_Report_Interrupted_Tool_Calls.md) · 261229 — replay resumes from recorded results; this measures what the model does when the interrupted call has no recorded result and the harness must say so
- **see also** [Let's Integrate AI Agents in Event-Sourced Systems — Divakar Kumar, FlyersSoft](260729_Blog_Lets_Integrate_AI_Agents_In_Event_Sourced_Systems_Divakar_Kumar.md) · 260729

# Introducing the Databricks AI Index: The state of enterprise AI tokenomics

**Source** Databricks · 2026-11-16 · [original](https://www.databricks.com/blog/introducing-databricks-ai-index-state-enterprise-ai-tokenomics) · The Databricks AI Product and Engineering Team
**Difficulty** L2 · **Verdict** KEEP

## Summary
- Gateway telemetry from 10k+ firms shows fast switching: single-provider firms fell from 64% to 28% and open-weight token share rose from 7.3% to 30.9% (July–November 2026).
- Cost per task, not token price, decides cost: two coding models tie at 89.1% success at $0.05 vs $1.62 per task, and a cheap-token model costs $11.97 after 140 turns.
- Spend is concentrated: the median user spent $2.49 against $699.74 at p99 (~281x), so budgets should follow the spend distribution.

## Progression
[「Making Fable Cheaper Than Opus」(260713)](260713_Blog_Making_Fable_Cheaper_Than_Opus.md) showed from one agent's sessions that a model dearer per token can be cheaper per task; [「Introducing Cursor Router」(260722)](260722_Blog_Introducing_Cursor_Router.md) priced routing per commit, net of switching cost. The Databricks AI Index repeats that unit of account on its own coding benchmark (two models tied at 89.1% success cost $0.05 and $1.62 per task, and a cheap-token model needing 140 turns ends among the most expensive) and adds what neither had: gateway telemetry across 10k+ firms on how fast enterprises switch providers, how much traffic has moved to open-weight models, and how concentrated per-user spend is. It is market data, not a new routing mechanism.

- **prev** [Making Fable Cheaper Than Opus](260713_Blog_Making_Fable_Cheaper_Than_Opus.md) · 260713 — the per-token versus end-to-end cost counterexample from one agent's sessions, repeated on a benchmark: a cheap-token model that needs 140 turns per task ends among the most expensive
- **prev** [Introducing Cursor Router](260722_Blog_Introducing_Cursor_Router.md) · 260722 — cost per unit of completed work rather than per token, now as gateway telemetry across 10k+ firms: provider switching, open-weight share and per-user spend concentration

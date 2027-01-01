# Position in the data stack — middleware that stores no rows

## Overview
- **Vendor**: Wren AI
- **Product**: Wren AI OSS
- **Subsystem**: positioning
- **Doc URL**: https://docs.getwren.ai/oss/concepts/stack_position
- **Captured at**: 2026-08-19
- **Topics**: middleware positioning, no row storage, warehouse preserved, context layer, governed execution plane, agent-native interface, neutrality on centralization

## Summary
Wren positions itself as a **middleware layer sitting "between your data infrastructure and the agents querying it"**, and is emphatic that it displaces nothing: **"Wren AI does not replace your warehouse, your transformation pipeline, or your existing semantic layer."** On storage the statement is unambiguous — **"Wren AI does not store rows. Your warehouse keeps storing rows. Wren AI sends planned SQL there for execution."**

It provides three things: an agent-facing context layer (MDL, memory, skills), a governed SQL execution plane with access policies, and an agent-native interface that needs no UI maintenance. The stated philosophy: **"leave the existing stack in place, add one inspectable layer on top, give every agent the same governed surface."**

**Notably, the page takes no position on centralization versus distribution.** It neither argues that data should be consolidated nor that it should stay at its sources; it assumes data remains wherever it already is, and does not mention federation, data movement, or copying.

> ⚠️ **Scope correction (2026-08-20).** This page is `docs.getwren.ai/**oss**/` and **Wren AI is open core** — see [Open core boundary](260820_open_core_boundary.md). The neutrality recorded here is the **free tier's** positioning statement. Competitive read (4)'s formulation — *"they published the thesis; on the evidence of the product docs they did not build the mechanism"* — rests on OSS docs alone, and the mechanism may exist priced rather than absent. What survives unchanged is the narrower and better-evidenced point: **the scarce asset is the implementation plus the correctness contract, not priority of authorship.** ([Commercial tier](260820_commercial_agentic_mode.md) examines the paid product; nothing there documents cross-source joins either, but the capture did not go looking — treat the federation question as still open at that tier.) **Update 2026-08-20:** the *OSS* half is now settled against Wren by repo evidence — the MDL manifest carries one top-level `data_source` dialect enum, and the vendor's SDK docs state *"Cross-project joins must happen in Python, not in SQL."* See [Connect your database](260819_connect_data_sources.md). Read (3) below therefore stands for the free tier; read (4) remains scoped to it.

## Snapshot context
The primary-source counterweight to the vendor's own thesis writing. The blog line — [The future is a data fabric and mesh woven by AI agents (260109)](../../ontology/260109_Blog_future_data_fabric_mesh_woven_ai_agents_wren_ai.md), which inherits *"the era of the Great Centralization is officially dead; the future is distributed"* from its 2025-11-25 predecessor — argues a strong distributed-architecture position. This page, the product's own statement of where it sits, argues none. Read with [Connect your database](260819_connect_data_sources.md), which supplies the mechanical reason.

## Key Insights

### What it claims to be
| | Claim |
|---|---|
| Layer | middleware, *between* infrastructure and agents |
| Replaces | nothing — warehouse, pipeline, existing semantic layer all preserved |
| Stores | **no rows** — "your warehouse keeps storing rows" |
| Delivers | context layer + governed execution plane + agent-native interface |

### The thesis/product gap
The vendor's blog names a **named shift** ("Permanent Pipelines" → "Ephemeral Joins"), a **pattern** (Just-in-Time Integration), and a **whole picture** (Agentic Data Mesh). None of that vocabulary appears here. The documented product is an additive, neutral layer that leaves the customer's architecture exactly as it found it.

## Practical Takeaways
- "Wren AI does not store rows" is a clean, checkable claim and a strong enterprise posture; it is worth stating as plainly as this.
- A vendor's thought-leadership and its product documentation can hold materially different positions. The docs are what the buyer deploys.
- Additive positioning ("replaces nothing") lowers adoption friction and simultaneously forfeits the architectural argument.

## Related Posts
- [Connect your database](260819_connect_data_sources.md)
- [MCP server](260819_mcp_server.md)
- 「AIP Virtual Tables」

## Competitive read

⭐ **The finding here is a gap between what Wren *writes* and what Wren *ships*, and it materially changes how the archive should treat their thesis line.**

(1) **The storage invariant: "Wren AI does not store rows."** Stated as an identity claim rather than a feature — the original sources stay authoritative, no separate large store — and it is the posture Snowflake and Databricks do not take. **Qualified 2026-08-20 — the same words carry a cost.** "Does not store rows" is precisely what **forecloses** engine-level cross-source joins: a join without pushdown needs somebody holding both sides, and Wren routes that to the caller's Python ([Connect your database](260819_connect_data_sources.md)). The question this decides: whether "stores no rows" admits a transient, query-scoped hold for the duration of a join, or forbids any hold at all. → `docs/spec/federation.md`, `docs/spec/data_layer.md`.

(2) **⭐ But the distribution *thesis* lives only in the blog, and the product documentation is neutral.** The federation (no-lakehouse) thesis has two halves — distributed sources, and question-time binding. **This page shows only the first half is in the product, and even that only as a passive consequence of being middleware.** Wren does not argue distribution; it declines to have an opinion and sits on whatever is already there. That is not the federation thesis — it is neutrality that happens to be compatible with it. → `docs/spec/federation.md`.

(3) **Reading (2) together with [Connect your database](260819_connect_data_sources.md) resolves why.** A project binds one profile and one `data_source`. If the product cannot join across sources, the strong distributed claim cannot be made from the product — only from the blog. **"Ephemeral Joins" describes an architecture the shipped OSS product does not appear to execute.** That is the sharpest competitive fact surfaced in this batch and it should not be asserted outward without the verification named in that file.

(4) **Consequence for positioning.** The reading that the nearest competitor published the distributed-sources thesis first needs qualifying: they published the **thesis**; on the evidence of the product docs they did not build the **mechanism**. The idea is convergent and public, so the scarce asset is the implementation of the cross-source join plus the correctness contract in [Correctness](260819_correctness.md) — a better place to stand than priority of authorship. The question this decides: whether a federation position is held as an argument or as a shipped, bounded mechanism. → `docs/spec/federation.md`.

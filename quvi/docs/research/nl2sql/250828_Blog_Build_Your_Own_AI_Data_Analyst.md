# Build Your Own AI Data Analyst

**Source** Cognition · 2025-08-28 · [original](https://cognition.com/blog/ai-data-analyst) · The Cognition Team (Cognition / Devin)
**Difficulty** L2 · **Verdict** KEEP
- **Source access**: The `cognition.com` page is a **stub whose body is two links** to a two-part guide at `devin.ai/ai-data-analyst-1` and `-2` — the same pattern as the already-registered Coding Agents 101 stub. The stub itself was read directly and confirms the date and structure. **The two-part guide is behind a Cloudflare challenge and could not be fetched.** The setup specifics below are carried from the 2026-08-21 daily-news reading of that guide and are therefore **unverified against the source**; treat the *shape* of the setup as reliable and any individual detail as needing re-verification before it is relied on.

## Summary
- Cognition replaced its internal analytics request queue with a general coding agent pointed at the analytics repo and an MCP-wrapped warehouse CLI.
- There is no purpose-built text-to-SQL stack: schema is read live at question time and the whole context is a static README plus one knowledge note.
- Every answer ships with a BI deep-link so the asker can re-run and verify the SQL themselves.

## Progression
This is the **chronologically earliest member** of the in-house-data-agent lineage in nl2sql — 2025-08-28, roughly a month before [「Inside Our In-House Data Agent」](251001_Inside_Our_In_House_Data_Agent.md) (OpenAI's Kepler, raw SQL over rich metadata). Upstream sits [「Uber QueryGPT」](240919_Uber_QueryGPT.md), a bespoke four-agent pipeline.

The claim-level delta: **no purpose-built text-to-SQL stack at all** — point a general coding agent at the analytics repo and an MCP-wrapped warehouse CLI — which is the stance Kepler and WorkOS reach months later, with verification pushed out to a **BI deep-link** rather than an internal validator. Cognition is heavily registered here but nowhere in nl2sql, and its near-twin customer case study was previously curated out, so this is the first-party version of a once-rejected thesis. The lineage is dense inside an already-populated production line and the artifact is an L2 how-to whose only evidence is a "days/weeks → minutes" claim, so CORE is demoted to KEEP.

The lineage's Slack-native installment, [「Building DataBot: An Always-On Data Assistant」](260206_Building_DataBot_Always_On_Data_Assistant.md), sits between Kepler and WorkOS Studio and shares this post's delivery premise (meet the asker in the tool they already use) while keeping a purpose-built assistant rather than a general coding agent — the contrast that makes the no-stack-at-all stance legible as a choice.

- **next** [Inside Our In-House Data Agent](251001_Inside_Our_In_House_Data_Agent.md) · 251001 — Chronologically earliest member of the in-house-data-agent lineage; Kepler reaches the same stance a month later
- **next** [Building DataBot: Always-On Data Assistant](260206_Building_DataBot_Always_On_Data_Assistant.md) · 260206 — in-house-data-agent lineage: general coding agent vs a purpose-built Slack-native assistant
- **next** [Building Reliable Data Analytics Agents: Lessons from the KDD Cup](261008_Blog_Building_Reliable_Data_Analytics_Agents_Lessons_From_The_KDD_Cup.md) · 261008 — Cognition pointed a general coding agent at an MCP-wrapped warehouse with a README as context; the KDD Cup team folds every source into one SQLite and briefs the agent with a preflight schema scout before the loop
- **rival** [QueryGPT — Natural Language to SQL Using Generative AI](240919_Uber_QueryGPT.md) · 240919 — Bespoke four-agent NL2SQL pipeline vs. a general coding agent with no NL2SQL stack at all

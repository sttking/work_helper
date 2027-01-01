# Scaling Managed Agents: Decoupling the brain from the hands

**Source** Anthropic · 2026-02-04 · [original](https://www.anthropic.com/engineering/managed-agents) · Lance Martin, Gabe Cemaj, Michael Cohen (Anthropic)
**Difficulty** L2 · **Verdict** CORE

## Summary
- A harness encodes what the model can't yet do, so every capability jump silently turns some of that scaffolding into dead weight — interfaces must outlast the model generation that motivated them.
- Anthropic's Managed Agents answer is to decouple the brain (Claude + harness) from the hands (execution environment), virtualizing the monolithic container into session, harness, and sandbox.
- Externalizing session state ends the container-as-"pet" problem and lets sandboxes be provisioned only when needed, cutting p50 TTFT ~60% and p95 by over 90%.

## Progression
[Building Effective Agents (241219)](241219_Building_Effective_Agents.md) laid out the basic principles of agent design, and [Harness Engineering (250801)](250801_Harness_Engineering.md) defined the harness concept. [Effective Harnesses for Long-Running Agents (251126)](251126_Effective_Harnesses_For_Long_Running_Agents.md) deepened the harness patterns for long-running agents. This post draws on the lessons Anthropic learned building its own Managed Agents service, presenting an architecture that **physically separates** the harness from the execution environment (sandbox) and the session state (session). Where prior harness-engineering discussions focused on "what to do inside the harness," this post addresses the infrastructure-level problem of "how to deploy and operate the harness itself."

- **prev** [Building Effective Agents](241219_Building_Effective_Agents.md) · 241219
- **prev** [Effective Harnesses for Long-Running Agents](251126_Effective_Harnesses_For_Long_Running_Agents.md) · 251126
- **prev** [Harness Engineering](250801_Harness_Engineering.md) · 250801
- **next** [Every Company Can Now Be a Mini-AGI](260402_blog_dorsey_every_company_mini_agi.md) · 260402
- **next** [Multi-Agents: What's Actually Working](260422_blog_cognition_multi_agents_whats_actually_working.md) · 260422
- **next** [Claude for Long-Horizon Tasks — Lance Martin, Anthropic](260722_Blog_Claude_For_Long_Horizon_Tasks_Lance_Martin_Anthropic.md) · 260722 — same author: keeps the session/harness/sandbox architecture and adds the context-engineering rationale the earlier post never drew
- **next** [Build durable agents with Temporal and Lakebase](260908_Blog_Build_Durable_Agents_With_Temporal_And_Lakebase.md) · 260908 — both externalize run state so a replacement worker resumes after a crash; this splits the replay history from a queryable application projection

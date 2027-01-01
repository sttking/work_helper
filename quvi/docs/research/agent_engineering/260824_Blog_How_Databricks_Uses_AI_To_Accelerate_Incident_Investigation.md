# How Databricks Uses AI to Accelerate Incident Investigation

**Source** Databricks · 2026-08-24 · [original](https://www.databricks.com/blog/how-databricks-uses-ai-accelerate-incident-investigation) · Avijeet Gupta, Bhuban Seth, Kusum Madarasu (Databricks)
**Difficulty** L2 · **Verdict** KEEP
- **Source access**: article body read in full. All operating figures are first-party self-report; the architecture is described but **not ablated**, and no before/after MTTR measurement is given beyond quoted testimony.

## Summary
- Context assembly — not diagnosis — consumed 60–80% of incident investigation time, so the platform was built to gather evidence rather than to automate root-cause reasoning.
- Domain expertise is federated: 150+ teams author their own composable agentic runbooks over a shared API layer, instead of one central agent encoding everyone's knowledge.
- Deterministic checks run before open-ended reasoning, every conclusion links to raw evidence, and low confidence is stated rather than papered over.

## Progression
This attaches to **`AA-DeterministicInfra`** (deterministic scaffolding around probabilistic agents) at its incident/SRE cluster. The nearest prior is [Using RL Agent to Detect and Remediate ETL Pipeline Failures](260628_Blog_Using_RL_Agent_To_Detect_And_Remediate_ETL_Pipeline_Failures.md) (rules first, learning confined to bounded choices).

The claim-level delta is that it **quantifies the context-assembly bottleneck at 60–80%** and adds an org-scaling mechanism the line lacks — **federated team-owned runbooks over a shared API layer at 150+ teams**, reported first-party rather than as a vendor showcase. This is not a Databricks series installment; the only adjacent prior Databricks-side entry is a different vendor and topic. Neighbor saturation is dense (~7 members) and the delta is a natural quantified extension of a thesis the line already holds, so **CORE is demoted to KEEP**. Worth carrying as a real gap: the system is **silent on write authority and remediation** — its scope is read-only investigation, which is exactly what the line's write-gate members are about.

- **prev** [Introducing Omnigent: A Meta-Harness to Combine, Control and Share Your Agents](260613_Blog_Introducing_Omnigent_A_Meta_Harness_To_Combine_Control_And_Share_Your_Agents.md) · 260613
- **next** [How Snowflake Cut Variance Commentary to Minutes with AI](261208_Blog_How_Snowflake_Cut_Variance_Commentary_To_Minutes_With_AI.md) · 261208 — Databricks runs deterministic checks before open-ended reasoning and links every conclusion to raw evidence; Snowflake's no-evidence-no-sentence rule writes nothing when the rules find no material driver
- **peer** [Using RL Agent to Detect and Remediate ETL Pipeline Failures](260628_Blog_Using_RL_Agent_To_Detect_And_Remediate_ETL_Pipeline_Failures.md) · 260628
- **see also** [Beyond the Harness: End-to-End Optimization of Context Artifacts for Enterprise Text-to-SQL](../nl2sql/260824_Paper_Beyond_The_Harness_End_To_End_Optimization_Of_Context_Artifacts_For_Enterprise_Text_To_SQL.md) · 260824

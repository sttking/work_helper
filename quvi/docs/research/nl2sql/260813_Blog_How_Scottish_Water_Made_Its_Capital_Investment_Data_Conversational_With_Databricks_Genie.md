# How Scottish Water Made Its Capital Investment Data Conversational With Databricks Genie

**Source** Databricks · 2026-08-13 · [original](https://www.databricks.com/blog/how-scottish-water-made-its-capital-investment-data-conversational-databricks-genie) · Sourav Gulati, Poppy Harvey (Databricks)
**Difficulty** L2 · **Verdict** KEEP

## Summary
- Scottish Water's "SPARK" puts capital-investment data behind a Teams question, routed by a Copilot supervisor agent to a Genie space over MCP.
- The Genie space is treated as **deployable configuration** — Asset Bundles, dev/test/prod workspaces, Azure DevOps promotion with a manual production approval gate.
- Accuracy is defended by a **repeatable benchmark suite** re-run whenever the space definition or the underlying data changes, not by one-time validation.

## Progression
This attaches to the Databricks-Genie enterprise-platform line at its **customer-deployment** branch. [Unlocking semantics for AI: How Mercedes-Benz Korea built trusted "Talk to Data" at scale](260611_Blog_Unlocking_Semantics_For_AI_How_Mercedes_Benz_Korea_Built_Trusted_Talk_To_Data_At_Scale.md) established the authoring-and-validation half of that branch (DAX→metric-view migration, a five-phase validation reaching a 100%-match benchmark); 「Introducing the next generation of Databricks Genie」 (260426, since removed from the collection) established the platform half (semantic-asset reuse, Unity Catalog grounding, MCP and account-level chat); and 「How a major freight railroad scaled pipeline creation with Genie Code」 (260812, since removed from the collection) is the most recent customer installment on the code-generation side.

The delta here is a **deployment-lifecycle claim** the authoring-side posts do not carry: a Genie space as environment-parameterised, idempotently deployed configuration promoted dev → test → prod behind a regression-benchmark gate, surfaced inside Teams through a Copilot supervisor → Genie MCP hop. This is the *n*th installment from the same vendor on an already-dense line (roughly eleven Genie-family entries), and its quantitative claims are extrapolated estimates rather than measured accuracy, so it is a solid practice datapoint rather than new evidence.

- **peer** [Unlocking semantics for AI: How Mercedes-Benz Korea built trusted "Talk to Data" at scale](260611_Blog_Unlocking_Semantics_For_AI_How_Mercedes_Benz_Korea_Built_Trusted_Talk_To_Data_At_Scale.md) · 260611

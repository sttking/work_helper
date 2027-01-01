# Built for Agents: The Case for Spark Declarative Pipelines

**Source** Databricks · 2026-10-23 · [original](https://www.databricks.com/blog/built-agents-case-spark-declarative-pipelines) · Lisa Cao, Sudhanva Huruli
**Difficulty** L3 · **Verdict** CORE
- **⚠️ Vendor benchmark**: Databricks measuring its own framework (one agent, Opus 4.8); a public reproduction repository is offered but the numbers are not independently verified.

## Summary
- On 528 agent-built pipelines (22 tasks × 12 messy datasets), declarative SDP used ~34× less cluster compute than procedural PySpark, as a dry run rejects structurally invalid code pre-execution.
- Declarative code was ~51% shorter and more uniform; completion was near-equal (258 vs 255 of 264), at ~2.3× the LLM tokens.
- Silent errors (clean run, wrong answer) did not fall: 27.7% procedural vs 32.2% declarative — pre-execution checks make failures cheap but leave logic to tests and review.

## Progression
[「DataFlow-Harness」(260718)](../agent_engineering/260718_Paper_DataFlow_Harness_Grounded_Code_Agent_Platform_Editable_LLM_Data_Pipelines.md) had an agent build platform-native DAGs through typed mutations instead of free-form scripts and reported lower cost on a 12-task benchmark. This post runs the same choice, declarative Spark Declarative Pipelines against procedural PySpark, over 528 agent-built pipelines and separates what the declarative surface buys from what it does not: a dry run rejects structurally invalid code before execution, so compute and code size fall, but the silent-error rate does not. [「Using RL Agent to Detect and Remediate ETL Pipeline Failures」(260628)](../agent_engineering/260628_Blog_Using_RL_Agent_To_Detect_And_Remediate_ETL_Pipeline_Failures.md), from the same vendor, put deterministic structure around the agent at repair time; this one puts it at authoring time and measures its limit, since a structural check makes failure cheap without making a wrong answer visible.
- **prev** [DataFlow-Harness: A Grounded Code-Agent Platform for Constructing Editable LLM Data Pipelines](../agent_engineering/260718_Paper_DataFlow_Harness_Grounded_Code_Agent_Platform_Editable_LLM_Data_Pipelines.md) · 260718 — has the agent build typed platform DAGs instead of free-form scripts and reports lower cost; this measures the same choice on 528 pipelines and finds silent errors do not fall
- **see also** [Using RL Agent to Detect and Remediate ETL Pipeline Failures](../agent_engineering/260628_Blog_Using_RL_Agent_To_Detect_And_Remediate_ETL_Pipeline_Failures.md) · 260628

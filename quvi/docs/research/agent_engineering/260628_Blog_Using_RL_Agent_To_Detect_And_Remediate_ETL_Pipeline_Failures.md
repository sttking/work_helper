# Using RL Agent to Detect and Remediate ETL Pipeline Failures

**Source** Anna Marie Benzon — AI Engineer · 2026-06-28 · [original](https://youtu.be/LrGCT7G_rU8) · Anna Marie Benzon — AI Engineer (conference talk)
**Difficulty** L3 · **Verdict** CORE

## Summary
- The expensive part of an ETL failure is not the failure but everything around it — inspection, diagnosis, choosing a safe repair, rerunning, and proving the data wasn't made worse.
- So it separates three concerns: deterministic rules establish facts, a small interpretable Q-learning policy makes the bounded choice, and an external guard holds authority — escalation included.
- The honest finding is that reliability came from that structure, not from RL: the learned policy only matched an equivalent hand-written deterministic one.

## Progression
This is a hands-on, operations-focused entry in the collection's **agent-reliability / bounded-autonomy** cluster. Its escalation-as-capability stance — designing "I should not do this automatically" into the action space rather than trusting the model to notice — is exactly the gap quantified by [Do Agents Know What They Can't Do? Evaluating Feasibility Awareness in Tool-Using Agents](../agent_evaluation/260527_Do_Agents_Know_What_They_Cant_Do_Feasibility_Awareness_Tool_Using_Agents.md), which found LLM agents false-continue on infeasible tasks up to 73.9% of the time — empirical justification for *architecting* the boundary instead of learning it. Its "policy proposes → safety layer checks → override/escalate, with structured feedback" loop is the tabular-RL cousin of From Risk Classification to Action Plan Remediation: A Guardrail Feedback Driven Framework for LLM Agents (TRIAD's proceed/refuse/update tripartite guardrail). And it is the RL-decision-engine sibling of 「How My Agents Self-Heal in Production (260403)」, which similarly gates autonomous remediation on statistical confidence (Poisson regression detection) and a triage step before acting.

- **next** [Schemas That Hold: Verified Agentic Ingestion of Heterogeneous Scientific Tables into Relational Databases](261108_Paper_Schemas_That_Hold_Verified_Agentic_Ingestion_Of_Heterogeneous_Scientific_Tables_Into_Relational_Databases.md) · 261108 — rules for facts, learning for bounded choices, guards for authority; carried to ingestion with approval before schema and load and quarantine with a reason
- **empirical_backup** [Do Agents Know What They Can't Do? Evaluating Feasibility Awareness in Tool-Using Agents](../agent_evaluation/260527_Do_Agents_Know_What_They_Cant_Do_Feasibility_Awareness_Tool_Using_Agents.md) · 260527
- **peer** 260604 · [How Databricks Uses AI to Accelerate Incident Investigation](260824_Blog_How_Databricks_Uses_AI_To_Accelerate_Incident_Investigation.md) · 260824
- **see also** [Built for Agents: The Case for Spark Declarative Pipelines](../ontology/261023_Blog_Built_For_Agents_The_Case_For_Spark_Declarative_Pipelines.md) · 261023

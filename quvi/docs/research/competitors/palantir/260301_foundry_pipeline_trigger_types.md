# Pipeline Trigger Types — Scheduling Automation Reference

## Overview
- **Vendor**: Palantir
- **Product**: Foundry
- **Subsystem**: building-pipelines
- **Doc URL**: https://www.palantir.com/docs/foundry/building-pipelines/triggers-reference
- **Captured at**: 2026-03-01
- **Topics**: pipeline scheduling, event trigger, time trigger, compound trigger, data-driven automation, change propagation


## Summary
Foundry's trigger system is the core mechanism that controls automatic pipeline execution, offering three types: Time Trigger, Event Trigger, and Compound Trigger. The Time Trigger sets periodic execution with a cron-like schedule syntax; the Event Trigger launches a pipeline in reaction to platform events such as dataset updates, logic changes, job successes, and schedule-run completions. The Compound Trigger nests multiple triggers arbitrarily with AND/OR logical operators, enabling sophisticated orchestration that runs when many conditions are simultaneously met or when even one is met. Through this, you can implement data-driven automation where, when source data changes, the pipeline runs automatically and the change propagates all the way to downstream datasets and ontology objects.

## Snapshot context
Whereas [「Ontology Architecture — Object Backend Overview」](260301_foundry_object_backend_architecture.md) covered the overall service structure of the ontology backend — the pipeline by which the Object Data Funnel loads an index from data sources into Object Storage — this document describes the trigger mechanisms (Time/Event/Compound) that decide **when to launch that pipeline automatically**.

## Key Insights

### The 3 trigger types
- **Time Trigger**: a periodic-execution trigger based on a cron expression. Used when a pipeline must run at a fixed interval (hourly, daily, weekly, etc.).
- **Event Trigger**: a reactive trigger activated when an internal platform event occurs. Suitable for pipelines that respond immediately to source-data changes.
- **Compound Trigger**: a compound trigger that combines multiple triggers with AND/OR logical operators. Expresses scenarios that run only after multiple upstream datasets have all been updated, or that run if even one of several conditions is satisfied.

### Event-trigger semantics
- **Dataset Updated**: activated when new data is written to a dataset or a modification occurs. The most common trigger for detecting upstream data changes.
- **New Logic**: activated when a pipeline's transformation logic (code) changes. Useful when automatic re-execution is needed after a code deployment.
- **Job Succeeded**: activated when a specific job completes successfully. Used to launch a subsequent pipeline conditioned on the completion of a preceding job.
- **Schedule Ran**: activated when an associated schedule completes its run. Suitable for using another schedule's completion as a chaining condition.
- An event trigger becomes "satisfied" at the moment it occurs and retains that state until the entire condition is met within a compound trigger and the pipeline runs. It resets after the pipeline runs.

### Compound-trigger combination rules
- **AND combination**: the pipeline runs only when all sub-triggers are simultaneously in the satisfied state. For example, used for a scenario that runs a join pipeline only after 3 upstream datasets have all been updated.
- **OR combination**: the pipeline runs if even one of the sub-triggers is satisfied. Suitable when a change in any of several sources must be reflected immediately.
- **Arbitrary Nesting**: AND and OR can be freely nested to express complex execution conditions. E.g., a combination like `(A updated AND B updated) OR (daily at 9:00)` is possible.

## Architecture / Approach
```
+------------------+       +------------------+       +------------------+
|   Time Trigger   |       |  Event Trigger   |       | Compound Trigger |
|  (cron schedule) |       | (dataset updated,|       |  (AND / OR nest) |
|                  |       |  new logic, job  |       |                  |
|                  |       |  succeeded, etc.)|       |                  |
+--------+---------+       +--------+---------+       +--------+---------+
         |                          |                          |
         +-----------+--------------+--------------------------+
                     |
                     v
            +--------+---------+
            |     Schedule     |
            | (evaluate trigger|
            |  → decide run)   |
            +--------+---------+
                     |
                     v
            +--------+---------+
            |    Pipeline      |
            | (run transform)  |
            +--------+---------+
                     |
                     v
            +--------+---------+
            |     Dataset      |
            | (store results)  |
            +--------+---------+
                     |
                     v
            +--------+---------+
            |    Ontology      |
            | (Object sync)    |
            +--------+---------+
```

## Practical Takeaways
- Use a Time Trigger for **periodic report/aggregation pipelines**. Suitable when execution must occur on a fixed cycle regardless of how frequently the source data changes.
- Use the Dataset Updated event trigger for **pipelines that need real-time data reflection**. Whenever the source data is updated, the downstream pipeline launches automatically.
- Use an AND compound trigger for **pipelines that join multiple upstream datasets**. Running only after all sources have been updated prevents inconsistencies caused by partial data.
- Use the New Logic event trigger when **automatic testing/re-execution after a code change** is needed. A pattern similar to a CI/CD pipeline can be applied to data pipelines.
- Understand the satisfaction-persistence characteristic of compound triggers. In an AND combination, if some events occur first, the state is retained until the rest are satisfied, so data sources that arrive asynchronously can be combined safely.

## Related Posts
- [Ontology Query Compute Usage](260301_foundry_ontology_query_compute_usage.md)


## Competitive read

Foundry's trigger algebra decides *when* an unattended pipeline fires. Each point names the question the vendor's rule settles and links the section holding the other side; nothing about that side is stated here.

(1) **Foundry configures only *when to fire* — cron, four event kinds, AND/OR compound nesting — and needs no second axis for *how far the run may act*, because a pipeline is a deterministic transform whose behaviour on firing is fixed by its own code.** The unbounded-authority observation is therefore not a gap in Foundry; it is a property of running deterministic code. The question this decides: when the thing fired is an *authoring agent* rather than a transform, what bounds its action unattended — a grade on the caller (who opened the session), a bound on the evidence (what kind of drift may be applied without a person), or a bound on the operation (which irreversible actions may run unattended at all)?

(2) **Satisfaction-persistence in an AND compound: an event stays satisfied until the whole condition is met, then resets**, which safely combines asynchronously-arriving sources. The question: whether a periodic maintenance pass that depends on several sources fires on its own schedule and takes whatever is there, or waits until *all* constituent sources have refreshed.

(3) **New Logic as a trigger is CI/CD applied to data** — a change in transform code is itself an event in the trigger graph, so downstream rebuilds follow without anyone tracking them. The question: who notices that an input moved — the consumer tracking every input it was built from, or the input's owner announcing the change. → `docs/spec/semantic_layer_retrieval.md`.

(4) **_DEFER on the scheduling machinery itself — the subject is cron/schedule/build orchestration of an ETL tier, which no product spec (`docs/spec/`) covers._** The one transferable point is (1).

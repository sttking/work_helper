# How Snowflake Executes Distributed Batch Inference Workloads at Scale

**Source** Snowflake · 2026-05-20 · [original](https://www.snowflake.com/en/blog/engineering/snowflake-batch-inference-jobs-spcs/) · Kaleb Dickerson, Haoran Yu, Jiewen Huang (Snowflake)
**Difficulty** L2 · **Verdict** CORE

## Summary
- Snowflake's `run_batch()` turns one API call into a five-stage pipeline: Parquet materialization, SPCS provisioning, a Ray cluster, partitioned workers, and a `_SUCCESS`-marked output stage.
- Batch economics come from loading model weights once per worker and reusing them, with data, models and results never leaving the Snowflake perimeter.
- The co-located vLLM server is chosen *despite* its overhead rather than to avoid it — long-running LLM requests make the networking cost negligible, and one architecture then covers batch and online.

## Progression
This post belongs to a different axis from the vLLM and speculative-decoding lineage — **distributed orchestration of offline/batch inference**. On that axis this Snowflake blog works at the cluster level — orchestration (SPCS + Ray) that distributes and schedules batch jobs across many nodes, a layer above the single-server pipelining that squeezes offline batch throughput out of one or a few GPU servers. Its concern is **throughput-first batch** execution over large data rather than online low-latency serving (continuous batching, spec-decode), making it complementary to the online serving flow. So read it from an independent perspective, but the way it uses vLLM (co-located server) is the point of contact where the same engine as the online lineage is reused in a batch context.


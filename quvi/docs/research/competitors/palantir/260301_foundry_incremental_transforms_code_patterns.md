# Incremental Transforms — Code Patterns & Examples

## Overview
- **Vendor**: Palantir
- **Product**: Foundry
- **Subsystem**: code-examples
- **Doc URL**: https://www.palantir.com/docs/foundry/code-examples/incremental-transforms-transforms
- **Captured at**: 2026-03-01
- **Topics**: incremental transforms, @incremental decorator, Python transforms, write modes, read modes, snapshot-to-incremental


## Summary
An official document summarizing the code patterns for Foundry's incremental transforms. Using the `@incremental()` decorator, a PySpark transform can process only the newly added or changed data rather than reprocessing the entire dataset on every run. The `ctx.is_incremental` branch separates the logic for the first run (snapshot) from incremental runs, and various incremental patterns are implemented by combining write mode (`modify`=append, `replace`=overwrite) and read mode (`current`=latest input, `previous`=prior output). Representative patterns include the snapshot-to-incremental transform (extracting only new rows via a left anti join) and incremental aggregation (re-aggregating after a union of the previous result and new data).

## Snapshot context
Whereas [「Incremental Pipelines」](260301_foundry_incremental_pipelines_overview.md) covered the concepts of the APPEND/SNAPSHOT transaction model and incremental build chaining, this document presents the concrete patterns for implementing those concepts in Python code — the `@incremental()` decorator, write/read modes, snapshot-to-incremental transforms, and incremental aggregation.

## Key Insights

### @incremental() decorator
- Applying the `@incremental()` decorator to a transform function lets Foundry automatically determine whether to run incrementally
- **Incremental run mode**: processes only the data changed since the previous run — saving processing time and compute cost
- **Non-incremental run mode**: reprocesses the entire dataset on the first run or due to a schema change, etc.
- The `ctx.is_incremental` flag lets you branch logic by determining whether the current run is incremental

### Write/Read modes
- **`set_mode("modify")`**: appends new rows to the existing output. Suitable for cumulative data pipelines
- **`set_mode("replace")`**: overwrites the entire output. Used when the previous result must be updated, as in incremental aggregation
- **read mode `'current'`**: reads the latest snapshot of the input dataset
- **read mode `'previous'`**: reads the output data produced by the previous run — used as the comparison basis for a left anti join

### Key code patterns

**1. Basic incremental transform**
```python
from transforms.api import transform, Input, Output, incremental

@incremental()
@transform(
    my_input=Input("/path/to/input"),
    my_output=Output("/path/to/output"),
)
def compute(ctx, my_input, my_output):
    if ctx.is_incremental:
        # Incremental run: process only new data
        new_data = my_input.dataframe('current')
        my_output.set_mode("modify")
    else:
        # Full snapshot run
        new_data = my_input.dataframe('current')
        my_output.set_mode("replace")

    my_output.write_dataframe(new_data)
```

**2. Snapshot-to-incremental transform (left anti join)**
```python
@incremental()
@transform(
    my_input=Input("/path/to/input"),
    my_output=Output("/path/to/output"),
)
def compute(ctx, my_input, my_output):
    current_input = my_input.dataframe('current')

    if ctx.is_incremental:
        previous_output = my_output.dataframe('previous')
        # Extract only new rows not previously processed via a left anti join
        new_rows = current_input.join(previous_output, on="id", how="left_anti")
        my_output.set_mode("modify")
        my_output.write_dataframe(new_rows)
    else:
        my_output.set_mode("replace")
        my_output.write_dataframe(current_input)
```

**3. Incremental aggregation (merge previous + new)**
```python
from pyspark.sql import functions as F

@incremental()
@transform(
    my_input=Input("/path/to/input"),
    my_output=Output("/path/to/output"),
)
def compute(ctx, my_input, my_output):
    new_data = my_input.dataframe('current')
    new_agg = new_data.groupBy("category").agg(F.sum("value").alias("total"))

    if ctx.is_incremental:
        previous_agg = my_output.dataframe('previous')
        # Union the previous aggregation result with the new aggregation, then re-aggregate
        combined = previous_agg.unionByName(new_agg)
        result = combined.groupBy("category").agg(F.sum("total").alias("total"))
    else:
        result = new_agg

    my_output.set_mode("replace")
    my_output.write_dataframe(result)
```

### API reference
| Parameter | Description |
|---------|------|
| **semantic_version** | Bump the version when the transform logic changes to force a non-incremental re-run |
| **require_incremental** | When set to `True`, blocks non-incremental runs — guarantees an incremental-only pipeline |
| **snapshot_inputs** | Forces the specified inputs to always be read in snapshot (full) mode |
| **allow_retention** | Allows data retention across runs — used for stateful processing |
| **strict_append** | Restricts to append-only writes — prevents modification/deletion of existing rows |

## Architecture / Approach

```
┌─────────────────────────────────────────────────────────────┐
│                    Incremental Transform Flow                │
├─────────────────────────────────────────────────────────────┤
│                                                              │
│  Input Dataset                                               │
│  ┌──────────┐     ┌──────────────────┐                       │
│  │ Snapshot  │────→│ @incremental()   │                       │
│  │ (full)    │     │ decorated        │                       │
│  └──────────┘     │ transform fn     │                       │
│                    │                  │                       │
│                    │ ctx.is_incremental?                      │
│                    │   ├─ True:                               │
│                    │   │  read 'current' (new data)           │
│                    │   │  read 'previous' (prior output)      │
│                    │   │  → diff / merge / append             │
│                    │   │  → set_mode("modify"|"replace")      │
│                    │   │                                      │
│                    │   └─ False:                              │
│                    │      read 'current' (full snapshot)      │
│                    │      → full recompute                    │
│                    │      → set_mode("replace")               │
│                    └──────────┬───────┘                       │
│                               │                              │
│                               ▼                              │
│                    ┌──────────────────┐                       │
│                    │  Output Dataset  │                       │
│                    │  (modify/replace)│                       │
│                    └──────────────────┘                       │
└─────────────────────────────────────────────────────────────┘
```

## Practical Takeaways
- For **large append-only data** (logs, events), the `set_mode("modify")` + left anti join pattern is most effective — adding only new rows without a full reprocess
- For **aggregation pipelines**, use the `set_mode("replace")` + union re-aggregation pattern — updating the previous result each time
- You must bump `semantic_version` whenever the transform logic changes to maintain data integrity — failing to update the version can produce incorrect incremental results
- Use `require_incremental=True` only in a limited way for pipelines where a non-incremental run is never permitted (e.g., real-time streaming post-processing)
- Use `strict_append` to protect data integrity, but it cannot be used when aggregation or modification is required

## Related Posts
- [Ontology Architecture — Object Backend Overview](260301_foundry_object_backend_architecture.md)


## Competitive read

The furthest document in the corpus — PySpark transform code for a build tier that no product spec (`docs/spec/`) covers. Two items survive the distance, both about *cache-invalidation contracts* rather than about incremental compute.

(1) **`semantic_version` is a manually-bumped correctness dependency, and that is the anti-pattern to note.** The doc's own warning — "failing to update the version can produce incorrect incremental results" — makes logic changes a human-memory obligation with silent wrong output as the failure mode. The invalidation key is declared by hand rather than derived from what the artifact was built from. The question: whether the invalidation key of a derived artifact is declared by a person or derived from its inputs, and whether the duty to announce a change sits with the input's owner or with the consumer. Worth citing whenever a derived artifact needs an invalidation key. → `docs/spec/semantic_layer_retrieval.md`, `docs/spec/document.md`.

(2) **`require_incremental` / `strict_append` are capability gates, not instructions** — the guarantee is enforced by the runtime refusing a non-conforming run, not by asking the author to comply. The question: whether a read-only or append-only guarantee is enforced as a capability of the executor or as an instruction to the author (or to the model). → `docs/spec/nl2sql_runtime.md`.

(3) **_DEFER on everything else — the subject is PySpark transform execution, which no product spec (`docs/spec/`) covers._** The decorator, read/write modes, left-anti-join and union-re-aggregate patterns all presume Foundry owns a PySpark build tier. Recorded here so the file's remaining 90% is not re-litigated at the next review.

# Sandbox session — a Jupyter-shaped namespace that survives the turn

## Overview
- **Vendor**: Microsoft (Microsoft Research, via Azure AI Foundry Labs)
- **Product**: Data Formulator
- **Subsystem**: code-execution sandbox, agent tool-call economics
- **Doc URL**: https://github.com/microsoft/data-formulator/blob/main/docs/dev-guides/12-sandbox-session.md
- **Source verified against**: `~/src/ref/data-formulator` @ `5477f0e2` (2026-08-15)
- **Captured at**: 2026-08-24
- **Topics**: warm worker pool, namespace persistence, cross-turn state, tool-round economics, sandbox isolation, parquet serialization
- **Source language**: the `dev-guides/` set is written in **Chinese** (14 of 15 files; only `15-dataframe-serialization.md` is English). Every quotation below is **an English translation made at capture** of the Chinese original — not the vendor's wording, and not checkable without opening the source.

## Summary

The execution tier under the transform. A `_WarmWorkerPool` keeps subprocesses with `pandas`/`numpy`/`duckdb` pre-imported; `SandboxSession` leases one for an agent turn and makes the Python namespace **persist across tool calls within that turn**, *"like a Jupyter kernel"*.

The motivation is stated as a cost problem, with an issue number attached (`design-docs/issues/001-data-agent-excessive-tool-calls.md`, problem D): without persistence each `explore()` / `execute_python()` call started a fresh namespace, so the model *"forced to re-import and re-read the data every time, **wasting tool rounds**."*

The worker protocol is a four-shape message: a 3-tuple `(code, allowed_objects, workspace_path)` for the legacy fresh-namespace mode, the same plus `True` for persistent mode, `"__clear_ns__"` to wipe and return the worker to the pool, and `None` to kill it.

**Cross-turn persistence goes to disk.** Because the agent object is created per HTTP request, exhausting tool rounds and clicking "continue exploring" would otherwise discard every DataFrame. So `save_namespace()` writes the live frames to `scratch/_explore_ns/*.parquet` with a `_manifest.json`, and the next turn's `restore_namespace()` reads them back.

## Snapshot context

The third leg of the Microsoft capture, after [stack position](260824_data_formulator_stack_position.md) (where computation happens) and [the loader contract](260824_data_loader_contract.md) (what may be asked of a source). This one is about **what the agent's execution surface remembers** — the axis on which the two products differ without either being obviously right.

## Key Insights

- **Isolation is a warm subprocess, not a container.** `create_sandbox("local")` is the default; `"docker"` exists. The local worker installs audit hooks that block `subprocess`/`shutil`/`socket`/`http` imports, `os.system`/`exec`/`spawn`/`fork`, network access and out-of-workspace file reads, then runs `exec(code, namespace)`.
- **Only two of four agents opt in.** `DataAgent` (via `explore()`) and `DataLoadingAgent` (via `execute_python`) hold sessions. `DataTransformationAgent` and `DataRecAgent` stay on the fresh-namespace path — they retry by re-executing a complete standalone script, so shared state would be a hazard rather than a saving.
- **The saving is measured in tool rounds, not seconds.** The whole design targets round count: fewer calls spent re-establishing state the model already built.

## Competitive read

Vendor positions, each with the section that holds the other side. Nothing about that side is stated here; it is read at the anchor.

**(1) The execution surface carries a heap across tool calls, and pays for it.** The namespace persists within a turn *"like a Jupyter kernel"*, and the price is visible in the design: a lease protocol, an explicit `"__clear_ns__"` message, and a disk-serialization path for the cross-turn case. A statement that only means something given `df1` from three calls ago is not a reusable artifact on its own. The question this decides: what carries across a turn — a heap or the conversation — and whether each execution call is a complete statement that can be inspected, re-run, gate-checked and harvested as a gold candidate. → `docs/spec/conversation.md`, `docs/spec/nl2sql_runtime.md`, `docs/spec/suggestion.md`.

**(2) The problem solved is tool rounds spent re-establishing context, and the saving is measured in round count.** A persistent namespace is one remedy; the *measurement* is the transferable part — round-count attributable to re-derivation (re-reading a schema already seen, re-running a probe whose result is already in the trajectory). `Q?: is round-count attributable to re-derivation measured anywhere, what share of agent rounds re-fetch something already in the trajectory, and is the remedy caching, prompt placement, or nothing?` → `docs/spec/nl2sql_runtime.md`, `docs/spec/conversation.md`.

**(3) Their own guardrail argues the other way for the agents that retry.** Two of their four agents refuse the shared namespace *because they retry*, and retry needs each execution to be complete on its own — the case for a stateless, per-call execution contract, made by the same team and scoped to the agents where correctness pressure is highest. Worth citing wherever a per-call stateless contract is questioned. → `docs/spec/nl2sql_runtime.md`.

**(4) DEFER — the pool and the audit-hook list.** _DEFER — the subject is a warm worker pool and an import blocklist for agent-authored general-purpose code, which no product-architecture section covers. The audit-hook inventory becomes a reference only if a code-execution tool is ever admitted through the external-tool seam. → `docs/spec/mcp_client.md`._

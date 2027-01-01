# Fast Regex Search: Indexing Text for Agent Tools

**Source** Cursor · 2026-03-23 · [original](https://cursor.com/blog/fast-regex-search) · Vicent Marti (Cursor)
**Difficulty** L3 · **Verdict** CORE

## Summary
- Agents love `grep`, which turns tool latency into a product problem: on a large Enterprise monorepo `rg` takes over 15 seconds and stalls the loop.
- Cursor's answer is a client-side sparse n-gram index — deterministic character-pair weights emit variable-length n-grams, maximal while indexing and minimal while querying.
- Any such index only narrows candidates and each survivor is still scanned deterministically, which is the reason the index has to sit on the client rather than a server.

## Progression
An engineering report focused on optimizing the tool performance of coding agents, covering how the latency of the grep/search tools an agent uses becomes a bottleneck on large codebases, and the concrete techniques for solving it with text indexing.

**Cluster CA(blog)-Cursor-dogfooding: how Cursor uses Cursor** — a cluster of cases where internal Cursor teams apply their own product in operations. This post covers the *agent tool infrastructure (regex index)* aspect. Adjacent docs:
「How Technical Support at Cursor Uses Cursor (260303)」 — the Support team's MCP + sub-agent pattern ·
Keeping the Cursor app stable (260421) — operating client OOM caused by agentic features.

- **next** [Harness design for long-running application development](../agent_engineering/260324_blog_harness_design_long_running_apps_anthropic.md) · 260324

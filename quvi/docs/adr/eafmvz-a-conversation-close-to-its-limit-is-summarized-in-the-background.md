# eafmvz. A conversation close to its limit is summarized in the background — Decision Record

> Date: 2026-12-27
> Decision: The self-run loop starts the summary a compaction needs at 0.8 of the token count that starts the compaction, while the turn goes on or the person writes, and puts it in place at the limit. A System Admin can switch it off.
> Rejected: summarizing at the limit only — the person waits for the whole summary each time; putting the summary in place as soon as it is ready — it drops the original words earlier than the window needs; summarizing after every turn — most of those calls would never be used.
> 영향 도메인: orchestrator_adapter

## 1. Context

A compaction was one model call inside the turn. The turn stood still for it: 12 s a run on Qwen4-35B and 11 to 25 s a fold
on Qwen3.8-27B, both with a 32k window. The smaller the window, the more often this happens.

## 2. Decision

- The summary starts from a copy of the conversation at 0.8 of the limit, or when a turn ends above that point. One
  conversation has one such summary at a time.
- At the limit the summary replaces exactly the messages it was made from. Later messages stay. If it is still being
  written, the turn waits for the rest of it only.
- If it failed, or the messages it was made from have changed since, it is dropped and the loop folds as before.
- Subagents do not use it: their loops are short.

## 3. Why

Same made-up work with summarizing ahead off and on, on the in-house models. All runs recorded the same correct results.

| Mean seconds | off | on |
|---|---|---|
| Standing still for the summary, ledger job of 40 model calls, 35B (3 runs each) | 7.6 | 1.0 |
| The same, 27B (2 runs each) | 39.2 | 9.5 |
| Wait for the answer to a question asked 20 s after the last one, 35B (3 each) | 9.5 | 2.5 |
| The same, 27B (3 each; "off" is `main`) | 19.1 | 3.9 |

The number of summary calls did not grow, and the turn's own calls took as long as before while one ran (35B 0.89 s and 0.94 s,
27B 2.21 s and 2.22 s). Load from many conversations at once was not measured.
The cost is a second call at the same moment, and one wasted call when a conversation ends between 0.8 and the limit.

Others do the same. Claude's API documents it as compaction in the background: request it while the conversation continues,
then replace the prefix that was sent (`platform.claude.com/docs/en/build-with-claude/compaction-background`). Codex starts one
at a share of its limit and drops it when the history has changed (`codex-rs/core/src/session/async_compaction.rs`).

## 4. Consequences

- **`orchestrator_adapter.md`** — AGH-I36: a twelfth value, summarizing ahead, on by default.

## Appendix

### Changelog
- **2026-12-27** — Written.

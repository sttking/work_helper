# lg7k2p. A stall is warned about, then ended by a tool-free answer — Decision Record

⚠️ **Partially superseded by ADR [821ja0](821ja0-only-a-limit-stops-a-loop-and-at-a-limit-the-loop-answers.md)** (2026-11-04) — `forceFinalAfter` is retired: the stall counts only warn, and the forced final answer comes at the limits (`finalOnLimit`), on unless the node turns it off.

> Date: 2026-11-03
> Decision: besides the exact repeat limit, a tool-calling node can turn on per-node choices that warn about a stall (same tool, same kind of result back to back; same tool called many times) and, further, take the tools away for one last call so the model answers with what it has. All are off until the node sets them.
> Rejected: widening the repeat key to "same error, any arguments" — ADR pnt149 cut it because it ends legitimate exploration; ending the turn at the stall with an internal message — the user gets no answer; one global on/off — how a model stalls differs by model, and a choice for a weak one costs a strong one calls it needs; changing the sampling temperature on a length-cut retry — the request carries no temperature, so it is a change in every provider's request builder, left for its own decision.
> 영향 도메인: pipeline, quvibot

## 1. Context

pnt149 made the repeat limit exact: (tool, arguments, result). That is right for what it catches, and it leaves the loops operators now meet most:

- the Orchestrator calls AskData again and again where every result differs, and never writes the answer;
- `MakeDataResponse` has produced the answer and the model calls it again;
- the query agent keeps searching with `ExecuteSql` / `RetrieveCodeMapping` for a value the database does not hold;
- `GetTableSchema` / `ListTables` are called until a column or table shows up that the schema never had. The correct behaviour in the last two is to say it was not found, and a model that treats absence as a bug looks unintelligent.

Each runs to the loop cap and ends with an internal message.

## 2. Decision

Seven node-override choices, empty = off (`pipeline.md` PL-I10c): `noProgressWarnAfter`, `sameToolWarnAfter` (warn only), `forceFinalAfter`, `finalOnLimit`, `finalAfterDataResponse` (the next LLM call is made with `tool_choice` none and a user message to answer now), `textToolCallGuard` and `lengthRetryNudge` (response-shape repairs). The warnings and the forced turn say that "not found" is an acceptable answer.

## 3. Why

Warnings are cheap and strong models obey them; weak models do not, so the next step removes the tools instead of asking again. The forced turn is asked once per loop entry and tools stay off after it, so it cannot start a second loop; a call that still comes back is not run. The no-progress count is on consecutive calls of one tool and compares a masked shape of the result, which is what separates a stall from exploration that moves between tools or gets different answers. Choices are per node because they are tuned to a model, not to a product.

## 4. Consequences

- **`pipeline.md`** — PL-I10c.
- **`quvibot.md`** — BOT-I10 lists the new knobs.

## 5. Intended asymmetries / exceptions

- Error text is compared with quoted values and numbers masked, so two errors that differ only there are one kind; a stall can hide behind errors that differ in other words.
- `finalAfterDataResponse` is offered on the Orchestrator only: QuviBot, Prospector and the query agent do not call `MakeDataResponse`.
- The temperature on a length-cut retry is not changed (Rejected above).

## Appendix

### Changelog
- **2026-11-03** — Written.
- **2026-11-04** — `finalAfterDataResponse` taken off the query agent: it has no `MakeDataResponse` handler, so the choice did nothing there.
- **2026-11-04** — `forceFinalAfter` acts only on the warning counts that are on: the same-tool count when `sameToolWarnAfter` is on, the no-progress run when `noProgressWarnAfter` is on. With both warnings off it forces nothing.

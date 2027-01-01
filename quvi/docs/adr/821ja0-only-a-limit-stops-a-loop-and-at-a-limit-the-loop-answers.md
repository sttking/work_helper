# 821ja0. Only a limit stops an agent loop, and at a limit the loop answers without tools — Decision Record

> Date: 2026-11-04
> Decision: the stall counts (`noProgressWarnAfter`, `sameToolWarnAfter`) only warn; `forceFinalAfter`, which turned a count into a forced answer, is retired. The forced final answer is one on/off, `finalOnLimit` — at the loop cap or the repeated identical call limit, one tool-free answer — and it is on unless the node turns it off.
> Rejected: keeping `forceFinalAfter` and counting the warnings sent instead of the calls — still a call count, which cannot tell a stall from long legitimate work; keeping `finalOnLimit` off by default — the cap then ends with an internal message, which is never the better ending.
> 영향 도메인: pipeline, quvibot

## 1. Context

ADR [lg7k2p](lg7k2p-stalls-are-warned-then-answered-without-tools.md) gave a forced final answer two triggers on two knobs: `forceFinalAfter`, compared with the raw counts under the two warnings, and the switch `finalOnLimit`, at the limits. In use (IBK, v3.1.34, 2026-11-04):

- operators read "마지막 답 강제 횟수" as a number of warnings, but it compared calls; set equal to the warning counts, it replaced the warnings, so none was ever sent;
- a multi-step analysis question spread its calls over several tools, so no count reached 3; `finalOnLimit` was left off, as it is by default, and the loop ended at the cap with "최대 실행횟수 초과" and threw away what it had found.

## 2. Decision

- The warnings warn and never stop. A loop stops only at a limit: the loop cap (`maxIterations`) or the repeated identical call limit (`maxRepeatedFailures`, PL-I10b, which still warns, refuses, then ends).
- At either limit, `finalOnLimit` makes one tool-free call so the model answers with what it has and says what it could not find or finish. Empty = on.
- `forceFinalAfter` is retired. A value saved under it is ignored when read.
- The repeated identical call warning tells the model what follows the refusal: with `finalOnLimit` on, its tools are taken away; with it off, the turn ends with no answer.
- `finalAfterDataResponse` stays as it was: it ends on a success, not on a count.

## 3. Why

A count of calls is the wrong signal for stopping: a stall and a long legitimate analysis both call one tool many times, and only the latter is worth its calls. Warnings are cheap when wrong; stopping is not. The limits are the stopping points the operator already sets, so the forced answer belongs there, and one switch at one place is the rule an operator can predict. An answer from what the loop has, with what it could not finish said plainly, is better for the user than an internal message in every case, so it is the default.

## 4. Consequences

- **`pipeline.md`** — PL-I10b (what follows the refusal), PL-I10c (warnings only warn; the forced answer is at the limits; `finalOnLimit` empty = on).
- **`quvibot.md`** — BOT-I10 drops `forceFinalAfter` and gives `finalOnLimit` its own row, default on.

## 5. Intended asymmetries / exceptions

- `finalOnLimit` is the one loop choice whose empty value is on; the others stay off until the node sets them.
- Deployments that never touched the switch change behaviour on upgrade: a loop that hit a limit used to end with an internal message and now makes one more, tool-free, LLM call.

## Appendix

### Changelog
- **2026-11-04** — Written.

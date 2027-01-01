# pnt149. A repeated call is the same tool with the same arguments returning the same result — Decision Record

> Date: 2026-10-29
> Decision: the agent loops' repeat limit counts calls by (tool, arguments) and only when the result is also the same, success or error; one before the cap the result carries a note, at the cap the call is refused without running and the model gets one more turn, and calling it again ends the loop. Calls whose arguments do not decide the result (`TOOL_NOT_AVAILABLE`, `ARGS_PARSE_ERROR`, `MISSING_ARGUMENT`) are keyed by (tool, error).
> Rejected: counting the same error per tool whatever the arguments — it cuts retries with changed arguments, which every reference treats as progress; counting the same arguments regardless of result — it cuts a status read that is moving on; ending the turn at the cap without a refusal step — the model loses the chance to answer with what it has.
> 영향 도메인: pipeline, nl2sql_runtime, quvibot

## 1. Context

Every tool-calling loop (query agent, Orchestrator, QuviBot, Alchemist, Prospector) had a second stop besides the loop
cap: the same tool returning the same error N times in a row ended the turn, with a note on the result one before the
cap. The key was the error, not the arguments. That cut two ways. A model trying different arguments against a tool
whose error text does not change with the input ("not found") was stopped after three tries, which is exploration, not
a loop. And a model repeating the same successful call — getting back a result it already had — was never caught,
because only failures counted.

## 2. Decision

- **Unit.** A call repeats when tool, arguments (JSON, key order ignored) and result (with per-call IDs, timestamps and
  opaque tokens masked; numbers kept) are all the same. Success and error count alike.
- **Reset.** Different arguments are a different call. A different result for the same arguments restarts the count.
  Other calls in between do not reset it, so A/B ping-pong is caught.
- **Argument-free keys.** A call that never ran (`TOOL_NOT_AVAILABLE`), whose arguments could not be read
  (`ARGS_PARSE_ERROR`) or that lacks a required argument (`MISSING_ARGUMENT`) is keyed by (tool, error).
  `INVALID_ARGUMENT` is not: handlers use it for lookups that found nothing (`Join not found`, `Table not found`,
  `Tool not found`), where changing the name is exploration. `MISSING_ARGUMENT` is used only for a required field that is
  absent or blank, so the arguments do not change its result.
- **One response.** Identical calls in one LLM response count once.
- **Escalation, one knob** (`maxRepeatedFailures`, default 3, key unchanged): note at N − 1 (only when N − 1 ≥ 2), the
  next call with that key refused as `REPEATED_CALL` without running, one more turn, then the loop ends if the model
  calls the refused key again.

- **Wording.** The warning opens `WARN:` and the refusal `ERROR: not run.`; both lead with the instruction, quote the
  last error (code and the first 200 characters of its message) and say what to do instead, and the warning says that a
  refused call repeated ends the turn with no answer for the user. A bare "Note:" read as a remark the model could
  skip, and a prohibition with no alternative left it repeating the call. The guard names the arguments that were sent
  but not the one at fault — it cannot know; the handler's message does.

## 3. Why

Three agent harnesses were read in source before deciding; each contributed a part.

- **OpenHands** (`openhands-sdk/openhands/sdk/conversation/stuck_detector.py`,
  https://github.com/OpenHands/software-agent-sdk/blob/main/openhands-sdk/openhands/sdk/conversation/stuck_detector.py) —
  a loop is the same action with the same observation (`_event_eq` on both), success or error, and an alternating
  A/B pattern. Its action-error detector also requires the same arguments, and nudges the model at the threshold before
  stopping. For calls that failed validation it compares the validation errors' type and location instead of the
  arguments (`_same_error_action`), and it does not count parallel calls of one response against each other
  (`_invalid_calls_share_response`). This gave the unit, the argument-free key for argument failures and the
  one-response rule.
- **Gemini CLI** (`packages/core/src/services/loopDetectionService.ts`,
  https://github.com/google-gemini/gemini-cli/blob/main/packages/core/src/services/loopDetectionService.ts) — counts
  consecutive calls with the same tool and arguments. Its LLM loop judge states what is *not* a loop: "Retry with
  variation: re-attempting a failed operation with modified arguments", and getting different errors is "debugging
  progress"; repetition needs semantically equivalent arguments *and* the same outcome. This settled that the same
  error under changed arguments is not counted.
- **OpenClaw** (https://docs.openclaw.ai/tools/loop-detection) — the identical-error guard keys on tool, identical
  arguments and the same error; changed arguments, a changed error or a success clear it. At the block it refuses
  that exact action and gives the model one recovery turn. Its history detectors compare (tool, args, normalized
  outcome) with volatile fields ignored, warn first and block after. This gave the refusal step and the masking of
  volatile values only.

All three key on the arguments; none keys on the error alone. Where they differ — Gemini ignores the result — the
result-aware form was taken, because the same arguments returning a changed result is progress (a read whose answer
moved on).

## 4. Consequences

- **`pipeline.md`** — PL-I10b is rewritten to this rule.
- **`nl2sql_runtime.md`** — NR-C3 row 5 and NR-C4 follow PL-I10b; NR-C5 no longer feeds a failure count, only the end
  decision and the connection-failure row.
- **`quvibot.md`** — the `maxRepeatedFailures` knob row describes the new count. The stored key is unchanged, so saved
  values keep working.

## 5. Intended asymmetries / exceptions

- The same error under different arguments is not caught by this limit; it is left to the loop cap.
- A `MISSING_ARGUMENT` call cannot be refused before it runs, since its error is known only after the handler checks.
  It does nothing when it fails, so the next identical failure is taken as the refusal and the escalation stays the same.

## Appendix

### Changelog
- **2026-10-29** — Written.
- **2026-11-02** — Warning and refusal reworded: `WARN:`/`ERROR:` lead, last error quoted, what to do instead stated.
